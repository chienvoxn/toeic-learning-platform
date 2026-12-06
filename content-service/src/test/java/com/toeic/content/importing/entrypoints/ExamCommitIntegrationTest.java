package com.toeic.content.importing.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.importing.core.Sha256;
import com.toeic.content.importing.service.ExamImportService;
import com.toeic.content.importing.service.ExamImportFaultFixture;
import com.toeic.content.importing.service.ImportServiceResult.CommitResult;
import com.toeic.content.importing.data.JdbcImportJobRepository;
import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Import(ImportControllerIntegrationTest.TestRegistryConfig.class)
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ExamCommitIntegrationTest {

    @TempDir
    static Path tempStagingDir;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ImportControllerIntegrationTest.properties(registry, tempStagingDir);
    }

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ExamImportService importService;

    @Autowired
    private JdbcImportJobRepository jobs;

    @RepeatedTest(5)
    void simultaneousCommitsWriteOneQuiz() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        String bearer = "Bearer " + tokenService.issue(owner, "TEACHER");
        UUID job = UUID.fromString(uploadForCommit(mvc, bearer, examFile()));
        var start = new CyclicBarrier(2);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var tasks = List.of(threads.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return importService.commit(owner, job);
            }), threads.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return importService.commit(owner, job);
            }));
            var expected = importServiceResult(tasks.get(0).get(20, TimeUnit.SECONDS),
                    tasks.get(1).get(20, TimeUnit.SECONDS));
            assertThat(importService.commit(owner, job)).isEqualTo(expected);
        }
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?",
                Integer.class, owner)).isEqualTo(1);
        assertThat(jobs.listResults(job)).hasSize(1);
    }

    private static CommitResult.Committed importServiceResult(CommitResult first, CommitResult second) {
        CommitResult winner = first instanceof CommitResult.Committed ? first : second;
        assertThat(winner).isInstanceOf(CommitResult.Committed.class);
        CommitResult other = winner == first ? second : first;
        assertThat(other).isIn(winner, new CommitResult.Failure(
                com.toeic.content.importing.service.ImportServiceResult.ImportFailureCode.IMPORT_IN_PROGRESS,
                com.toeic.content.importing.core.ImportJobState.COMMITTING));
        return (CommitResult.Committed) winner;
    }

    @Test
    void failuresBeforeFinalCasRollbackAndRetryWhileAfterCommitFailurePreservesResults() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        for (String step : List.of("after_acquire_commit", "after_commit_quiz", "before_complete_commit",
                "after_commit_before_cleanup")) {
            UUID owner = UUID.randomUUID();
            String bearer = "Bearer " + tokenService.issue(owner, "TEACHER");
            UUID job = UUID.fromString(uploadForCommit(mvc, bearer, examFile()));
            var before = domainCounts();
            CommitResult interrupted;
            try (var hook = ExamImportFaultFixture.install(importService, actual -> {
                if (step.equals(actual)) {
                    throw new IllegalStateException("Injected commit failure");
                }
            })) {
                interrupted = importService.commit(owner, job);
            }
            assertThat(Files.exists(tempStagingDir.resolve(job.toString()).resolve("package.zip"))).isTrue();
            if (step.equals("after_commit_before_cleanup")) {
                assertThat(interrupted).isInstanceOf(CommitResult.Committed.class);
                assertThat(importService.commit(owner, job)).isEqualTo(interrupted);
            } else {
                assertThat(interrupted).isInstanceOf(CommitResult.Failure.class);
                assertThat(jobs.findById(job).orElseThrow().state().name()).isEqualTo("FAILED_COMMIT");
                assertThat(domainCounts()).isEqualTo(before);
                assertThat(importService.commit(owner, job)).isInstanceOf(CommitResult.Committed.class);
            }
            assertThat(domainCounts()).containsExactlyElementsOf(before.stream().map(count -> count + 1).toList());
        }
    }

    @Test
    void staleFenceRollsBackEveryDomainWrite() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        String bearer = "Bearer " + tokenService.issue(owner, "TEACHER");
        UUID job = UUID.fromString(uploadForCommit(mvc, bearer, examFile()));
        var before = domainCounts();
        var acquired = new CountDownLatch(1);
        var replaced = new CountDownLatch(1);
        long replacementFence;
        try (var hook = ExamImportFaultFixture.install(importService, step -> {
            if (step.equals("after_acquire_commit")) {
                acquired.countDown();
                try {
                    if (!replaced.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Fence takeover timed out");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        }); var worker = Executors.newSingleThreadExecutor()) {
            var stale = worker.submit(() -> importService.commit(owner, job));
            try {
                assertThat(acquired.await(10, TimeUnit.SECONDS)).isTrue();
                jdbcTemplate.update("UPDATE import_jobs SET lease_expires_at = now() - interval '1 second' WHERE import_id = ?", job);
                assertThat(jobs.takeOverExpiredCommit(job)).isTrue();
                var failed = jobs.findById(job).orElseThrow();
                var replacement = (JdbcImportJobRepository.AcquireCommitResult.Acquired)
                        jobs.acquireCommit(job, failed.version(), 300);
                replacementFence = replacement.fenceToken();
            } finally {
                replaced.countDown();
            }
            assertThat(stale.get(20, TimeUnit.SECONDS)).isInstanceOf(CommitResult.Failure.class);
        }
        assertThat(domainCounts()).isEqualTo(before);
        assertThat(jobs.findById(job).orElseThrow().state().name()).isEqualTo("COMMITTING");
        assertThat(jobs.failCommit(job, replacementFence)).isTrue();
        assertThat(importService.commit(owner, job)).isInstanceOf(CommitResult.Committed.class);
    }

    @Test
    void modifiedStagingChecksumFailsClosed() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        String bearer = "Bearer " + tokenService.issue(owner, "TEACHER");
        String job = uploadForCommit(mvc, bearer, examFile());
        var before = domainCounts();
        Files.writeString(tempStagingDir.resolve(job).resolve("package.zip"), "modified");
        mvc.perform(post("/ms/v1/contents/imports/" + job + "/commit")
                        .header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("IMPORT_CHECKSUM_MISMATCH"));
        assertThat(domainCounts()).isEqualTo(before);
        assertThat(jobs.findById(UUID.fromString(job)).orElseThrow().state().name()).isEqualTo("FAILED_COMMIT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"license_spdx", "attribution", "approved_at"})
    void registryRowChangedAfterValidationFailsClosed(String column) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        String bearer = "Bearer " + tokenService.issue(owner, "TEACHER");
        String job = uploadForCommit(mvc, bearer, examFile());
        var before = domainCounts();
        String sourceId = "synthetic-test-source@1";
        String update = "UPDATE content_sources SET " + column + " = ? WHERE source_id = ?";
        Object original = jdbcTemplate.queryForObject(
                "SELECT " + column + " FROM content_sources WHERE source_id = ?", Object.class, sourceId);
        Object changed = switch (column) {
            case "license_spdx" -> "CC0-1.0";
            case "attribution" -> "NONE";
            case "approved_at" -> java.time.OffsetDateTime.parse("2020-01-01T00:00:00Z");
            default -> throw new AssertionError(column);
        };
        try {
            jdbcTemplate.update(update, changed, sourceId);
            mvc.perform(post("/ms/v1/contents/imports/" + job + "/commit")
                            .header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.code").value("SOURCE_MISMATCH"));
            assertThat(domainCounts()).isEqualTo(before);
            assertThat(jobs.findById(UUID.fromString(job)).orElseThrow().state().name()).isEqualTo("FAILED_COMMIT");
        } finally {
            jdbcTemplate.update(update, original, sourceId);
        }
    }

    @Test
    void commitChecksAuthorizationBodyAndStateInContractOrder() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        String bearer = "Bearer " + tokenService.issue(owner, "TEACHER");
        String learner = "Bearer " + tokenService.issue(owner, "LEARNER");
        String base = "/ms/v1/contents/imports/";
        mvc.perform(post(base + "invalid/commit").header(HttpHeaders.AUTHORIZATION, bearer).content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.field").value("importId"));
        String job = uploadForCommit(mvc, bearer, examFile());
        String route = base + job + "/commit";
        mvc.perform(post(route).header(HttpHeaders.AUTHORIZATION, learner).content("{"))
                .andExpect(status().isForbidden());
        for (String state : List.of("REJECTED", "FAILED", "CANCELLED")) {
            jdbcTemplate.update("UPDATE import_jobs SET state = ? WHERE import_id = ?", state, UUID.fromString(job));
            mvc.perform(post(route).header(HttpHeaders.AUTHORIZATION, bearer).content("{}"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IMPORT_STATE_INVALID"))
                    .andExpect(jsonPath("$.details.state").value(state));
        }
        jdbcTemplate.update("UPDATE import_jobs SET state = 'EXPIRED' WHERE import_id = ?", UUID.fromString(job));
        mvc.perform(post(route).header(HttpHeaders.AUTHORIZATION, bearer).content("{}"))
                .andExpect(status().isGone()).andExpect(jsonPath("$.code").value("IMPORT_EXPIRED"));
    }

    private List<Integer> domainCounts() {
        return List.of("toeic_quizzes", "toeic_questions", "content_provenance", "import_job_results").stream()
                .map(table -> jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Integer.class))
                .toList();
    }

    @Test
    void commitIsIdempotentPrivateAndRequiresReviewToPublish() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        String bearer = "Bearer " + tokenService.issue(owner, "TEACHER");
        String other = "Bearer " + tokenService.issue(UUID.randomUUID(), "TEACHER");
        String importId = uploadForCommit(mvc, bearer, examFile());
        String route = "/ms/v1/contents/imports/" + importId + "/commit";

        mvc.perform(post(route).content("{")).andExpect(status().isUnauthorized());
        mvc.perform(post(route).header(HttpHeaders.AUTHORIZATION, other).content("{"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("IMPORT_NOT_FOUND"));
        mvc.perform(post(route).header(HttpHeaders.AUTHORIZATION, bearer).content("{\"extra\":true}"))
                .andExpect(status().isBadRequest());
        String body = commit(mvc, route, bearer);
        JsonNode result = objectMapper.readTree(body);
        JsonNode ref = result.path("resultRefs").get(0);
        UUID quiz = UUID.fromString(ref.path("id").asText());
        assertThat(result.size()).isEqualTo(3);
        assertThat(result.path("importId").asText()).isEqualTo(importId);
        assertThat(result.path("state").asText()).isEqualTo("COMMITTED");
        assertThat(ref.size()).isEqualTo(6);
        assertThat(ref.path("position").asInt(-1)).isZero();
        assertThat(ref.path("kind").asText()).isEqualTo("QUIZ");
        assertThat(ref.path("title").asText()).isEqualTo("Synthetic Part 5");
        assertThat(ref.path("status").asText()).isEqualTo("DRAFT");
        assertThat(ref.path("outputState").asText()).isEqualTo("ACTIVE");
        assertThat(body).doesNotContain("SECRETANSWER");
        assertThat(commit(mvc, route, bearer)).isEqualTo(body);
        assertThat(Files.exists(tempStagingDir.resolve(importId))).isFalse();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?",
                Integer.class, owner)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT correct_choice FROM toeic_questions WHERE quiz_id = ?",
                String.class, quiz)).isEqualTo("B");
        assertThat(jdbcTemplate.queryForObject("SELECT source_id FROM content_provenance WHERE resource_id = ?",
                String.class, quiz)).isEqualTo("synthetic-test-source@1");
        String quizRoute = "/ms/v1/contents/quizzes/" + quiz;
        mvc.perform(get(quizRoute)).andExpect(status().isNotFound());
        mvc.perform(get(quizRoute + "/draft").header(HttpHeaders.AUTHORIZATION, other))
                .andExpect(status().isNotFound());
        mvc.perform(post(quizRoute + "/publish").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                .andExpect(status().isConflict());
        assertThat(jdbcTemplate.queryForObject("SELECT published FROM toeic_quizzes WHERE quiz_id = ?",
                Boolean.class, quiz)).isFalse();
        jdbcTemplate.update("UPDATE content_provenance SET reviewed_at = now(), reviewed_by = ? WHERE resource_id = ?",
                owner, quiz);
        mvc.perform(post(quizRoute + "/publish").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                .andExpect(status().isOk());
    }

    @Test
    void samePackageCanCommitAgainOnlyAfterOutputIsMarkedDeletedByOwner() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID owner = UUID.randomUUID();
        String bearer = "Bearer " + tokenService.issue(owner, "TEACHER");
        MockMultipartFile file = multiQuizFile();
        String first = uploadForCommit(mvc, bearer, file);
        String base = "/ms/v1/contents/imports";
        JsonNode refs = objectMapper.readTree(commit(mvc, base + "/" + first + "/commit", bearer))
                .path("resultRefs");
        assertThat(refs.size()).isEqualTo(2);
        UUID quiz = UUID.fromString(refs.get(0).path("id").asText());
        UUID groupedQuiz = UUID.fromString(refs.get(1).path("id").asText());
        assertThat(jdbcTemplate.queryForMap("""
                SELECT count(*) AS amount, count(DISTINCT group_id) AS groups,
                       array_agg(position ORDER BY position)::text AS positions,
                       bool_and(passage_text = 'Synthetic passage') AS passages,
                       bool_and(explanation = '') AS missing_explanations,
                       bool_and(correct_choice = 'C') AS answers
                FROM toeic_questions WHERE quiz_id = ?
                """, groupedQuiz)).containsEntry("amount", 2L).containsEntry("groups", 1L)
                .containsEntry("positions", "{1,2}").containsEntry("passages", true)
                .containsEntry("missing_explanations", true).containsEntry("answers", true);
        assertThat(jdbcTemplate.queryForMap("SELECT part, premium FROM toeic_quizzes WHERE quiz_id = ?",
                groupedQuiz)).containsEntry("part", 6).containsEntry("premium", true);
        mvc.perform(post("/ms/v1/contents/quizzes/" + groupedQuiz + "/publish")
                        .header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0}"))
                .andExpect(status().isBadRequest());
        assertThat(importService.markOutputDeleted(UUID.randomUUID(), quiz)).isFalse();
        mvc.perform(multipart(base).file(file).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMPORT_ALREADY_COMMITTED"))
                .andExpect(jsonPath("$.details.importId").value(first))
                .andExpect(jsonPath("$.details.resultRefs[0].outputState").value("ACTIVE"));
        assertThat(importService.markOutputDeleted(owner, quiz)).isTrue();
        assertThat(importService.markOutputDeleted(owner, quiz)).isFalse();
        mvc.perform(multipart(base).file(file).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.details.resultRefs[0].outputState").value("DELETED"))
                .andExpect(jsonPath("$.details.resultRefs[0].title").value("Synthetic Part 5"))
                .andExpect(jsonPath("$.details.resultRefs[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.details.resultRefs[1].outputState").value("ACTIVE"));
        assertThat(importService.markOutputDeleted(owner, groupedQuiz)).isTrue();
        String second = uploadForCommit(mvc, bearer, file);
        assertThat(second).isNotEqualTo(first);
        assertThat(commit(mvc, base + "/" + second + "/commit", bearer)).doesNotContain(quiz.toString());
        mvc.perform(get(base + "/" + first).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("COMMITTED"))
                .andExpect(jsonPath("$.resultRefs[0].title").value("Synthetic Part 5"))
                .andExpect(jsonPath("$.resultRefs[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.resultRefs[0].outputState").value("DELETED"));
    }

    private MockMultipartFile examFile() throws Exception {
        return new MockMultipartFile("file", "exam.zip", "application/zip",
                ImportControllerIntegrationTest.buildSyntheticExamZip("SECRETANSWER-" + UUID.randomUUID()));
    }

    private MockMultipartFile multiQuizFile() throws Exception {
        var files = new LinkedHashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(examFile().getBytes()))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                files.put(entry.getName(), zip.readAllBytes());
            }
        }
        var manifest = (tools.jackson.databind.node.ObjectNode) objectMapper.readTree(files.remove("manifest.json"));
        var questions = (tools.jackson.databind.node.ArrayNode) objectMapper.readTree(files.get("questions.json"));
        var answers = (tools.jackson.databind.node.ArrayNode) objectMapper.readTree(files.get("answer-key.json"));
        manifest.withArray("quizzes").addObject().put("quizKey", "part6-sample").put("title", "Synthetic Part 6")
                .put("part", 6).put("premium", true).put("questionCount", 2);
        String passage = "passages/group-1.txt";
        for (int position = 1; position <= 2; position++) {
            String itemId = "group-1-" + position;
            var question = questions.get(0).deepCopy();
            ((tools.jackson.databind.node.ObjectNode) question).put("sourceItemId", itemId)
                    .put("quizKey", "part6-sample").put("part", 6).put("position", position)
                    .put("groupKey", "group-1").put("passageRef", passage)
                    .putObject("explanation").putNull("vi").putNull("en");
            questions.add(question);
            answers.addObject().put("sourceItemId", itemId).put("correct", "C");
        }
        files.put("questions.json", objectMapper.writeValueAsBytes(questions));
        files.put("answer-key.json", objectMapper.writeValueAsBytes(answers));
        files.put(passage, "Synthetic passage".getBytes(StandardCharsets.UTF_8));
        var entries = manifest.withArray("files").removeAll();
        for (var entry : files.entrySet()) {
            var digest = Sha256.digest(new ByteArrayInputStream(entry.getValue()));
            entries.addObject().put("path", entry.getKey()).put("sha256", digest.sha256()).put("bytes", digest.bytes());
        }
        files.put("manifest.json", objectMapper.writeValueAsBytes(manifest));
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(output)) {
            for (var entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return new MockMultipartFile("file", "multi.zip", "application/zip", output.toByteArray());
    }

    @Test
    void commitRecoversStuckCommittingJobWhenLeaseExpired() throws Exception {
        UUID owner = UUID.randomUUID();
        String bearer = "Bearer " + tokenService.issue(owner, "TEACHER");
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        String importId = uploadForCommit(mvc, bearer, examFile());

        jdbcTemplate.update("""
                UPDATE import_jobs
                SET state = 'COMMITTING',
                    lease_expires_at = now() - interval '5 minutes',
                    fence_token = fence_token + 1
                WHERE import_id = ?::uuid
                """, importId);

        CommitResult result = importService.commit(owner, UUID.fromString(importId));
        assertThat(result).isInstanceOf(CommitResult.Committed.class);
        assertThat(((CommitResult.Committed) result).resultRefs()).hasSize(1);
    }

    private String uploadForCommit(MockMvc mvc, String bearer, MockMultipartFile file) throws Exception {
        jdbcTemplate.update("""
                INSERT INTO content_sources (source_id, name, kind, url, revision, retrieved_at, license_spdx,
                    license_text_sha256, attribution, approval_ref, approved_at)
                VALUES ('synthetic-test-source@1', 'Synthetic test', 'SYNTHETIC_TEST',
                    'https://example.invalid/synthetic', '1', now(), 'CC-BY-4.0',
                    repeat('a', 64), 'Synthetic test', 'TEST-APPROVAL-1', now())
                ON CONFLICT DO NOTHING
                """);
        String json = mvc.perform(multipart("/ms/v1/contents/imports").file(file)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("VALIDATED"))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(json).path("importId").asText();
    }

    private static String commit(MockMvc mvc, String route, String bearer) throws Exception {
        return mvc.perform(post(route).header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse().getContentAsString();
    }
}
