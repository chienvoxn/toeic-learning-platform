package com.toeic.content.importing.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.data.ImportJobRecord;
import com.toeic.content.importing.data.JdbcImportJobRepository;
import com.toeic.content.importing.service.ExamImportFaultFixture;
import com.toeic.content.importing.service.ExamImportService;
import com.toeic.content.importing.service.ImportServiceResult.CommitResult;
import com.toeic.content.importing.service.ImportServiceResult.ImportFailureCode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Import(ImportControllerIntegrationTest.TestRegistryConfig.class)
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ExamCancelIntegrationTest {
    private static final String BASE = "/ms/v1/contents/imports";

    @TempDir
    static Path staging;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ImportControllerIntegrationTest.properties(registry, staging);
    }

    @Autowired WebApplicationContext context;
    @Autowired TokenService tokens;
    @Autowired JdbcTemplate jdbc;
    @Autowired JdbcImportJobRepository jobs;
    @Autowired ExamImportService imports;
    @Autowired ObjectMapper json;

    private MockMvc mvc;
    private UUID owner;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        owner = UUID.randomUUID();
    }

    @ParameterizedTest
    @EnumSource(names = {"VALIDATED", "FAILED_COMMIT"})
    void cancelsAndCleansOnlyOwnedJobAndRepeatedDeleteKeepsVersion(ImportJobState state) throws Exception {
        UUID id = seed(state);
        Path sibling = Files.writeString(Files.createDirectory(staging.resolve(UUID.randomUUID().toString()))
                .resolve("package.zip"), "keep");
        cancelled(id);
        assertThat(job(id).state()).isEqualTo(ImportJobState.CANCELLED);
        assertThat(job(id).version()).isEqualTo(1);
        assertThat(directory(id)).doesNotExist();
        assertThat(Files.readString(sibling)).isEqualTo("keep");
        cancelled(id);
        assertThat(job(id).version()).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(names = {"UPLOADING", "UPLOADED", "VALIDATING", "REJECTED", "FAILED", "EXPIRED"})
    void rejectsStatesWithoutCancelTransition(ImportJobState state) throws Exception {
        UUID id = seed(state);
        conflict(cancel(id, owner, "TEACHER"), "IMPORT_STATE_INVALID", state);
        assertThat(job(id).state()).isEqualTo(state);
        assertThat(directory(id)).exists();
    }

    @Test
    void authenticatesBeforePathAndDoesNotDiscloseOtherOwnersJobs() throws Exception {
        UUID id = seed(ImportJobState.VALIDATED);
        mvc.perform(delete(BASE + "/invalid")).andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        mvc.perform(delete(BASE + "/1-1-1-1-1").header(HttpHeaders.AUTHORIZATION, bearer(owner, "LEARNER")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.field").value("importId"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        UUID outsider = UUID.randomUUID();
        String missing = notFound(cancel(UUID.randomUUID(), outsider, "LEARNER"));
        assertThat(notFound(cancel(id, outsider, "LEARNER"))).isEqualTo(missing);
        assertThat(notFound(cancel(id, outsider, "TEACHER"))).isEqualTo(missing);
        cancel(id, owner, "LEARNER").andExpect(status().isForbidden())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        assertThat(job(id).state()).isEqualTo(ImportJobState.VALIDATED);
        assertThat(directory(id)).exists();
    }

    @Test
    void expiredCommitLeaseDoesNotAuthorizeCancellation() throws Exception {
        UUID id = seed(ImportJobState.COMMITTING);
        var original = job(id);
        assertThat(original.leaseExpiresAt()).isBefore(OffsetDateTime.now());
        conflict(cancel(id, owner, "TEACHER"), "IMPORT_IN_PROGRESS", ImportJobState.COMMITTING);
        assertThat(job(id)).isEqualTo(original);
        assertThat(directory(id)).exists();
    }

    @Test
    void cleanupFailureKeepsCancellationAndRepeatedDeleteCanClean() throws Exception {
        UUID id = seed(ImportJobState.VALIDATED);
        Path unexpectedFile = Files.writeString(directory(id).resolve("unexpected"), "test");
        cancelled(id);
        assertThat(job(id).state()).isEqualTo(ImportJobState.CANCELLED);
        assertThat(unexpectedFile).exists();
        Files.delete(unexpectedFile);
        cancelled(id);
        assertThat(directory(id)).doesNotExist();
    }

    @Test
    void samePackageCreatesNewJobAfterCancellation() throws Exception {
        var file = examFile();
        UUID id = upload(file);
        cancelled(id);
        assertThat(imports.commit(owner, id)).isEqualTo(new CommitResult.Failure(
                ImportFailureCode.IMPORT_STATE_INVALID, ImportJobState.CANCELLED));
        assertThat(quizCount()).isZero();
        UUID fresh = upload(file);
        assertThat(fresh).isNotEqualTo(id);
        assertThat(job(fresh).packageSha256()).isEqualTo(job(id).packageSha256());
        assertThat(job(fresh).state()).isEqualTo(ImportJobState.VALIDATED);
        assertThat(job(id).state()).isEqualTo(ImportJobState.CANCELLED);
    }

    @Test
    void committedJobRetainsDraftAndResult() throws Exception {
        UUID id = upload(examFile());
        assertThat(imports.commit(owner, id)).isInstanceOf(CommitResult.Committed.class);
        var refs = jobs.listResults(id);
        conflict(cancel(id, owner, "TEACHER"), "IMPORT_STATE_INVALID", ImportJobState.COMMITTED);
        assertThat(jobs.listResults(id)).isEqualTo(refs).hasSize(1);
        assertThat(quizCount()).isEqualTo(1);
        assertThat(job(id).state()).isEqualTo(ImportJobState.COMMITTED);
    }

    @RepeatedTest(5)
    void cancelAndCommitRaceHasExactlyOneWinner() throws Exception {
        UUID id = upload(examFile());
        var start = new CyclicBarrier(2);
        var cancelReturned = new CountDownLatch(1);
        try (var hook = ExamImportFaultFixture.install(imports, step -> {
            if ("after_acquire_commit".equals(step)) {
                try {
                    if (!cancelReturned.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("DELETE timed out");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        }); var threads = Executors.newFixedThreadPool(2)) {
            var commit = threads.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return imports.commit(owner, id);
            });
            var delete = threads.submit(() -> {
                try {
                    start.await(10, TimeUnit.SECONDS);
                    return cancel(id, owner, "TEACHER").andReturn().getResponse();
                } finally {
                    cancelReturned.countDown();
                }
            });
            var response = delete.get(20, TimeUnit.SECONDS);
            var committed = commit.get(20, TimeUnit.SECONDS);
            if (response.getStatus() == 204) {
                assertThat(committed).isEqualTo(new CommitResult.Failure(
                        ImportFailureCode.IMPORT_STATE_INVALID, ImportJobState.CANCELLED));
                assertThat(job(id).state()).isEqualTo(ImportJobState.CANCELLED);
                assertThat(quizCount()).isZero();
                assertThat(jobs.listResults(id)).isEmpty();
            } else {
                assertThat(response.getStatus()).isEqualTo(409);
                var body = json.readTree(response.getContentAsString());
                assertThat(body.path("code").asText()).isEqualTo("IMPORT_IN_PROGRESS");
                assertThat(body.path("details").path("state").asText()).isEqualTo("COMMITTING");
                assertThat(committed).isInstanceOf(CommitResult.Committed.class);
                assertThat(quizCount()).isEqualTo(1);
            }
        }
    }

    private UUID seed(ImportJobState state) throws Exception {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO import_jobs (import_id, kind, owner_user_id, state, package_sha256,
                                         package_bytes, expires_at, lease_expires_at, fence_token)
                VALUES (?, 'EXAM', ?, ?, ?, 1, now() + interval '1 hour', now() - interval '1 hour', 1)
                """, id, owner, state.name(), id.toString().replace("-", "").repeat(2));
        Files.writeString(Files.createDirectory(directory(id)).resolve("package.zip"), "staged");
        return id;
    }

    private ImportJobRecord job(UUID id) {
        return jobs.findById(id).orElseThrow();
    }

    private Path directory(UUID id) {
        return staging.resolve(id.toString());
    }

    private int quizCount() {
        return jdbc.queryForObject("SELECT count(*) FROM toeic_quizzes WHERE owner_user_id = ?", Integer.class, owner);
    }

    private ResultActions cancel(UUID id, UUID actor, String role) throws Exception {
        return mvc.perform(delete(BASE + "/" + id).header(HttpHeaders.AUTHORIZATION, bearer(actor, role)));
    }

    private String bearer(UUID actor, String role) {
        return "Bearer " + tokens.issue(actor, role);
    }

    private void cancelled(UUID id) throws Exception {
        cancel(id, owner, "TEACHER").andExpect(status().isNoContent())
                .andExpect(content().string(""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    }

    private static String notFound(ResultActions action) throws Exception {
        return action.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("IMPORT_NOT_FOUND"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse().getContentAsString();
    }

    private static void conflict(ResultActions action, String code, ImportJobState state) throws Exception {
        action.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.details.state").value(state.name()))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    }

    private MockMultipartFile examFile() throws Exception {
        return new MockMultipartFile("file", "exam.zip", "application/zip",
                ImportControllerIntegrationTest.buildSyntheticExamZip("SECRETANSWER-" + UUID.randomUUID()));
    }

    private UUID upload(MockMultipartFile file) throws Exception {
        String body = mvc.perform(multipart(BASE).file(file).header(HttpHeaders.AUTHORIZATION, bearer(owner, "TEACHER")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.state").value("VALIDATED"))
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).path("importId").asText());
    }
}
