package com.toeic.content.listening;

import static com.toeic.content.listening.ListeningTestFixtures.signingKey;
import static com.toeic.content.listening.entrypoints.ListeningController.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.listening.adapters.DiskMediaStorage;
import com.toeic.content.listening.adapters.PlaybackToken;
import com.toeic.content.listening.core.LessonService;
import com.toeic.content.listening.core.MediaQuota.Limits;
import com.toeic.content.listening.core.MediaService;
import com.toeic.content.listening.core.MediaSettings;
import com.toeic.content.listening.core.ModerationRepository.ReasonCode;
import com.toeic.content.listening.core.ModerationService;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker;
import com.toeic.content.listening.data.JdbcLessonRepository;
import com.toeic.content.listening.data.JdbcMediaRepository;
import com.toeic.content.listening.data.JdbcModerationRepository;
import com.toeic.content.listening.entrypoints.ExerciseController;
import com.toeic.content.listening.entrypoints.LessonController;
import com.toeic.content.listening.entrypoints.ListeningErrors;
import com.toeic.content.listening.entrypoints.ListeningUploadFilter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.servlet.filter.OrderedFormContentFilter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ListeningExerciseDatabaseIntegrationTest {
    private static final String LESSONS = BASE + "/lessons";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int BODY_LIMIT = 256 * 1024;
    private static final String INVALID = "VALIDATION_FAILED";
    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static String schema;

    @TempDir Path root;
    private final UUID owner = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final String serviceKey = signingKey();
    private final String jwtKey = signingKey();
    private final TokenService auth = new TokenService(jwtKey, JSON);
    private final String teacher = bearer(owner, "TEACHER");
    private final String learnerOwner = bearer(owner, "LEARNER");
    private final ListeningTestFixtures.TestClock clock = new ListeningTestFixtures.TestClock();
    private TransactionTemplate writes;
    private CoordinatedJdbc repositoryJdbc;
    private MockMvc mvc;
    private JdbcLessonRepository lessons;
    private ModerationService moderation;

    @BeforeAll
    static void migrate() {
        String url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        String user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        String password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        boolean configured = url != null && !url.isBlank() && user != null && !user.isBlank() && password != null;
        if (Boolean.parseBoolean(System.getenv("LISTENING_REQUIRE_DB_TESTS"))) {
            assertThat(configured).as("Listening requires all TOEIC_CONTENT_TEST_DB_* variables").isTrue();
        } else {
            assumeTrue(configured, "PostgreSQL fixture is not configured");
        }
        assertThat(url).as("Use a loopback PostgreSQL phase3b_* test database")
                .matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
        schema = "listening_exercise_" + UUID.randomUUID().toString().replace("-", "");
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();
        dataSource = new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(dataSource);
    }

    @AfterAll
    static void dropFixtureSchema() {
        if (jdbc != null) {
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @BeforeEach
    void setup() throws Exception {
        jdbc.execute("TRUNCATE listening_lessons CASCADE");
        repositoryJdbc = new CoordinatedJdbc(dataSource);
        lessons = new JdbcLessonRepository(repositoryJdbc);
        var manager = new DataSourceTransactionManager(dataSource);
        writes = new TransactionTemplate(manager);
        var reads = new TransactionTemplate(manager);
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var settings = new MediaSettings(new Limits(3, 1024, 3072), new Limits(20, 1024, 20480),
                1_048_576, 0, Duration.ofMinutes(30), Duration.ofMinutes(5), Duration.ofSeconds(10),
                Duration.ofSeconds(120), 5, 20);
        var storage = new DiskMediaStorage(root);
        var mediaRepo = new JdbcMediaRepository(jdbc);
        var media = new MediaService(mediaRepo, storage, lessons, settings, writes, clock);
        var tokens = new PlaybackToken(signingKey(), JSON, clock, settings.playbackTtl());
        var lessonService = new LessonService(lessons, lessons, mediaRepo, media,
                id -> new YoutubeVideoStatusChecker.Result(true, null), true, 50, 200, 20,
                writes, reads, clock);
        moderation = new ModerationService(lessons, mediaRepo, new JdbcModerationRepository(jdbc),
                storage, settings, clock);
        mvc = MockMvcBuilders.standaloneSetup(new LessonController(auth, lessonService, tokens, settings, serviceKey),
                        new ExerciseController(auth, new ListeningConfiguration().exerciseService(lessons, manager),
                                JSON, serviceKey))
                .setControllerAdvice(new ListeningErrors())
                .addFilters(new ListeningUploadFilter(), new OrderedFormContentFilter()).build();
    }

    @Test
    void replacesThreeQuestionsAndReadsNormalizedAnswerKeyAsOwner() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        UUID suppliedId = UUID.randomUUID();
        ObjectNode first = question(1, "  Where\nis the meeting?  ").put("questionId", suppliedId.toString())
                .put("correctChoice", "D").put("explanation", "  Listen\nagain.  ")
                .put("startMs", 0).put("endMs", 43_200_000);
        ((ObjectNode) first.get("options")).put("D", "  At the library  ");
        var written = body(replace(id, teacher, payload(0, List.of(question(3, "Third"), first,
                question(2, "Second"))))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")));
        assertThat(written.path("version").asLong()).isEqualTo(1);
        assertThat(written.path("questions")).hasSize(3);
        var saved = written.path("questions").get(0);
        assertThat(saved.path("position").asInt()).isEqualTo(1);
        assertThat(saved.path("questionId").asText()).isNotEqualTo(suppliedId.toString());
        assertThat(UUID.fromString(saved.path("questionId").asText())).isNotNull();
        assertThat(saved.path("prompt").asText()).isEqualTo("Where\nis the meeting?");
        assertThat(saved.path("options").path("D").asText()).isEqualTo("At the library");
        assertThat(saved.path("correctChoice").asText()).isEqualTo("D");
        assertThat(saved.path("explanation").asText()).isEqualTo("Listen\nagain.");
        assertThat(saved.path("endMs").asInt()).isEqualTo(43_200_000);
        assertThat(written.path("questions").get(1).path("options").has("D")).isFalse();
        assertThat(body(read(id, teacher).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")))).isEqualTo(written);
        assertThat(lessons.findById(id, false).orElseThrow().updatedAt())
                .isAfter(Instant.parse("2020-01-01T00:00:00Z"));
    }

    @Test
    void staleReplacementKeepsQuestionsAndVersion() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        var original = body(replace(id, teacher, payload(0, List.of(question(1, "Original"))))
                .andExpect(status().isOk()));
        error(replace(id, teacher, payload(0, List.of(question(1, "Replacement")))), 409, "STALE_VERSION");
        assertThat(body(read(id, teacher).andExpect(status().isOk()))).isEqualTo(original);
        assertThat(lessons.exerciseQuestionCount(id)).isEqualTo(1);
    }

    @Test
    void rejectsInvalidStructureAndQuestionSemanticsWithoutWrites() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        String[] invalidBodies = {
            "", "{", "[]", "{\"version\":0,\"questions\":[]} true",
            "{\"questions\":[]}", "{\"version\":0}", "{\"version\":0,\"questions\":null}",
            "{\"version\":0,\"questions\":{}}", "{\"version\":0.0,\"questions\":[]}",
            "{\"version\":\"0\",\"questions\":[]}", "{\"version\":-1,\"questions\":[]}",
            "{\"version\":9223372036854775808,\"questions\":[]}"
        };
        for (String invalidBody : invalidBodies) {
            error(replace(id, teacher, invalidBody), 400, INVALID).andExpect(jsonPath("$.details.field").exists());
        }
        ObjectNode duplicate = question(1, "Prompt");
        ((ObjectNode) duplicate.path("options")).put("B", " FIRST ");
        ObjectNode invalidD = question(1, "Prompt").put("correctChoice", "D");
        ObjectNode duplicateD = question(1, "Prompt");
        ((ObjectNode) duplicateD.path("options")).put("D", "third");
        ObjectNode invalidControl = question(1, "Prompt");
        ((ObjectNode) invalidControl.path("options")).put("A", "line\nbreak");
        for (var question : List.of(question(1, "Prompt").put("correctChoice", "E"), invalidD,
                question(1, "Prompt").put("startMs", 100).put("endMs", 100),
                question(1, "Prompt").put("startMs", 0),
                question(1, "Prompt").put("startMs", 0).put("endMs", 43_200_001),
                question(1, "Prompt").put("startMs", 0).put("endMs", 1.0),
                question(1, "Prompt").put("startMs", "0").put("endMs", 1),
                question(1, "Prompt").put("position", 1.0), question(2, "Gap"),
                question(1, "🙂".repeat(501)), duplicate, duplicateD, invalidControl,
                question(1, "\tControl before trim"), question(1, "Prompt").put("explanation", "bad\r"))) {
            error(replace(id, teacher, payload(0, List.of(question))), 400, INVALID)
                    .andExpect(jsonPath("$.details.field").exists());
        }
        error(replace(id, teacher, payload(0, List.of(question(1, "One"), question(1, "Duplicate")))), 400, INVALID);
        error(replace(id, teacher, payload(0, Collections.nCopies(31, question(1, "Prompt")))), 400, INVALID);
        read(id, teacher).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.questions").isEmpty());
    }

    @Test
    void enforcesByteLimitAndFullPutPrecedence() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        byte[] oversized = new byte[BODY_LIMIT + 1];
        String oversizedUtf8 = "é".repeat(BODY_LIMIT / 2) + "!";
        byte[] utf8 = oversizedUtf8.getBytes(StandardCharsets.UTF_8);
        assertThat(utf8).hasSize(BODY_LIMIT + 1);
        String empty = payload(0, List.of());
        String exact = empty + " ".repeat(BODY_LIMIT - empty.length());
        error(replace(id, null, oversized), 401, "UNAUTHORIZED");
        error(replace("bad-uuid", teacher, oversized), 400, INVALID).andExpect(jsonPath("$.details.field").value("id"));
        error(replace(id, bearer(other, "TEACHER"), oversized), 404, "NOT_FOUND");
        error(replace(id, learnerOwner, oversized), 403, "FORBIDDEN");
        error(replace(id, teacher, oversized), 413, "PAYLOAD_TOO_LARGE");
        error(replaceWithoutLength(id, utf8), 413, "PAYLOAD_TOO_LARGE");
        replaceWithoutLength(id, exact.getBytes(StandardCharsets.UTF_8)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        UUID privateId = lesson("PRIVATE", "PUBLISHED");
        error(replace(privateId, teacher, oversized), 413, "PAYLOAD_TOO_LARGE");
        error(replace(privateId, teacher, "{"), 400, INVALID).andExpect(jsonPath("$.details.field").value("body"));
        error(replace(privateId, teacher, payload(9, List.of(question(1, "")))), 400, INVALID)
                .andExpect(jsonPath("$.details.field").value("scope"));
        UUID archived = lesson("CATALOG", "ARCHIVED");
        error(replace(archived, teacher, "{\"version\":-1,\"questions\":[]}"), 400, INVALID)
                .andExpect(jsonPath("$.details.field").value("version"));
        error(replace(archived, teacher, payload(9, List.of(question(1, "")))), 409, "INVALID_STATE");
        error(replace(id, teacher, payload(0, List.of(question(1, "")))), 409, "STALE_VERSION");
        error(replace(id, teacher, payload(1, List.of(question(1, "")))), 400, INVALID)
                .andExpect(jsonPath("$.details.field").value("prompt"));
    }

    @Test
    void rejectsPrivateLessonsAfterPermissions() throws Exception {
        UUID id = lesson("PRIVATE", "PUBLISHED");
        error(read(id, teacher), 400, INVALID).andExpect(jsonPath("$.details.field").value("scope"));
        error(replace(id, teacher, payload(0, List.of())), 400, INVALID)
                .andExpect(jsonPath("$.details.field").value("scope"));
        error(read(id, learnerOwner), 403, "FORBIDDEN");
    }

    @Test
    void hidesLessonsFromOtherTeachersAdminsAndLearners() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        for (String role : List.of("TEACHER", "ADMIN", "LEARNER")) {
            String token = bearer(other, role);
            error(read(id, token), 404, "NOT_FOUND");
            error(replace(id, token, "{"), 404, "NOT_FOUND");
        }
        error(read(UUID.randomUUID(), teacher), 404, "NOT_FOUND");
        replace(id, bearer(owner, "ADMIN"), payload(0, List.of(question(1, "Prompt"))))
                .andExpect(status().isOk());
        read(id, bearer(owner, "ADMIN")).andExpect(status().isOk());
    }

    @Test
    void authenticatesBeforeReadingBodyAndRequiresExplicitWriteClaim() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        error(replace("bad-uuid", null, "{"), 401, "UNAUTHORIZED");
        error(replace(id, null, "{"), 401, "UNAUTHORIZED");
        error(replace(id, signedToken("TEACHER", List.of("content:write"), true), "{"), 401, "UNAUTHORIZED");
        error(mvc.perform(put(LESSONS + "/{id}/exercises", id)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("value=%")), 401, "UNAUTHORIZED");
        for (String ownerWithoutPermission : List.of(learnerOwner, signedToken("ADMIN", List.of(), false))) {
            error(read(id, ownerWithoutPermission), 403, "FORBIDDEN");
            error(replace(id, ownerWithoutPermission, "{"), 403, "FORBIDDEN");
        }
    }

    @Test
    void deniedExerciseWritesPreserveVersionAndQuestionRows() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        var original = body(replace(id, teacher, payload(0, List.of(question(1, "Original"))))
                .andExpect(status().isOk()));
        String change = payload(1, List.of(question(1, "Must not be saved")));
        error(replace(id, null, change), 401, "UNAUTHORIZED");
        error(replace(id, signedToken("TEACHER", List.of(), false), change), 403, "FORBIDDEN");
        error(replace(id, signedToken("ADMIN", List.of(), false), change), 403, "FORBIDDEN");
        for (String role : List.of("LEARNER", "TEACHER", "ADMIN")) {
            error(replace(id, bearer(other, role), change), 404, "NOT_FOUND");
        }
        assertThat(body(read(id, teacher).andExpect(status().isOk()))).isEqualTo(original);
        assertThat(lessons.exerciseQuestionCount(id)).isEqualTo(1);
        assertThat(lessons.findById(id, false).orElseThrow().version()).isEqualTo(1);
    }

    @Test
    void rejectsOversizedBodyWithExpiredJwtWithoutChangingSavedExercise() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        var original = body(replace(id, teacher, payload(0, List.of(question(1, "Original"))))
                .andExpect(status().isOk()));
        String expired = signedToken("TEACHER", List.of("content:write"), true);
        error(replace(id, expired, new byte[BODY_LIMIT + 1]), 401, "UNAUTHORIZED")
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        assertThat(body(read(id, teacher).andExpect(status().isOk()))).isEqualTo(original);
        assertThat(lessons.exerciseQuestionCount(id)).isEqualTo(1);
        assertThat(lessons.findById(id, false).orElseThrow().version()).isEqualTo(1);
    }

    @Test
    void sensitiveExerciseReadAndSnapshotErrorsHaveNoStore() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        error(mvc.perform(get(LESSONS + "/{id}/exercises", id)), 401, "UNAUTHORIZED")
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        error(read(id, learnerOwner), 403, "FORBIDDEN")
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        error(read(id, bearer(other, "TEACHER")), 404, "NOT_FOUND")
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        error(snapshot(id, signingKey()), 403, "FORBIDDEN")
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        error(mvc.perform(get(BASE + "/internal/lessons/not-a-uuid/exercise-snapshot")
                .header("X-Service-Key", serviceKey)), 400, INVALID)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    }

    @Test
    void simultaneousReplacementsCommitExactlyOneCompleteSet() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> concurrentPut(start, id, "First"));
            var second = pool.submit(() -> concurrentPut(start, id, "Second"));
            var a = first.get(10, TimeUnit.SECONDS);
            var b = second.get(10, TimeUnit.SECONDS);
            assertThat(List.of(a.getResponse().getStatus(), b.getResponse().getStatus()))
                    .containsExactlyInAnyOrder(200, 409);
            var successful = a.getResponse().getStatus() == 200 ? a : b;
            var rejected = successful == a ? b : a;
            assertThat(JSON.readTree(rejected.getResponse().getContentAsByteArray()).path("code").asText())
                    .isEqualTo("STALE_VERSION");
            var committed = JSON.readTree(successful.getResponse().getContentAsByteArray());
            assertThat(body(read(id, teacher).andExpect(status().isOk()))).isEqualTo(committed);
            assertThat(lessons.findById(id, false).orElseThrow().version()).isEqualTo(1);
            String winner = successful == a ? "First" : "Second";
            assertThat(lessons.exerciseQuestions(id)).extracting(q -> q.prompt())
                    .containsExactly(winner + " A", winner + " B");
        }
    }

    @Test
    void snapshotAndOwnerReadRemainConsistentAcrossConcurrentCommits() throws Exception {
        UUID id = lesson("CATALOG", "PUBLISHED");
        replace(id, teacher, payload(0, List.of(question(1, "Version 1")))).andExpect(status().isOk());
        assertConsistentReadDuringWrite(id, true, 1);
        assertConsistentReadDuringWrite(id, false, 2);
    }

    @Test
    void takedownHoldingLessonLockPreventsConcurrentReplacement() throws Exception {
        UUID id = lesson("CATALOG", "PUBLISHED");
        replace(id, teacher, payload(0, List.of(question(1, "Original")))).andExpect(status().isOk());
        var locked = new CyclicBarrier(2);
        var attemptingPut = new CountDownLatch(1);
        var putBackend = new AtomicInteger();
        repositoryJdbc.beforeQuery = sql -> {
            if (sql.contains("owner_user_id") && sql.endsWith("FOR UPDATE")) {
                putBackend.set(repositoryJdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                attemptingPut.countDown();
            }
        };
        repositoryJdbc.afterQuery = sql -> {
            if (sql.startsWith("SELECT * FROM listening_lessons WHERE lesson_id = ? FOR UPDATE")) {
                await(locked);
                assertPutIsBlocked(attemptingPut, putBackend);
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var takedown = pool.submit(() -> writes.execute(tx ->
                    moderation.takedown(other, id, 1, ReasonCode.ABUSE, null)));
            var put = pool.submit(() -> {
                await(locked);
                return error(replace(id, teacher, payload(1, List.of(question(1, "Rejected")))),
                        409, "INVALID_STATE").andReturn();
            });
            assertThat(takedown.get(10, TimeUnit.SECONDS).version()).isEqualTo(2);
            put.get(10, TimeUnit.SECONDS);
        } finally {
            repositoryJdbc.beforeQuery = null;
            repositoryJdbc.afterQuery = null;
        }
        assertThat(lessons.findById(id, false).orElseThrow().status().name()).isEqualTo("TAKEN_DOWN");
        assertThat(lessons.exerciseQuestions(id)).extracting(q -> q.prompt()).containsExactly("Original");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_moderation_log WHERE lesson_id = ?",
                Integer.class, id)).isEqualTo(1);
    }

    private void assertPutIsBlocked(CountDownLatch attemptingPut, AtomicInteger putBackend) {
        try {
            assertThat(attemptingPut.await(5, TimeUnit.SECONDS)).isTrue();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0",
                        Boolean.class, putBackend.get()))) {
                    return;
                }
                Thread.sleep(20);
            }
            throw new AssertionError("PUT did not wait on the takedown transaction");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while checking PostgreSQL lock", e);
        }
    }

    @Test
    void databaseRejectsInvalidAnswerKeyAndMediaWindows() {
        UUID id = lesson("CATALOG", "DRAFT");
        String insert = """
                INSERT INTO listening_exercise_questions (question_id, lesson_id, position, prompt,
                    option_a, option_b, option_c, correct_choice, start_ms, end_ms)
                VALUES (?, ?, 1, 'Prompt', 'First', 'Second', 'Third', ?, ?, ?)
                """;
        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), id, "D", null, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_exercise_correct_exists");
        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), id, "A", 0, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_exercise_window");
        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), id, "A", 0, 43_200_001))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_exercise_window");
        assertThat(lessons.exerciseQuestionCount(id)).isZero();
    }

    @Test
    void snapshotRequiresServiceKeyAndOnlyIncludesPublishedCatalogExercises() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        replace(id, teacher, payload(0, List.of(question(1, "Prompt")))).andExpect(status().isOk());
        error(snapshot(id, null), 403, "FORBIDDEN").andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        error(snapshot(id, signingKey()), 403, "FORBIDDEN");
        unavailable(id);
        action(id, "publish", 1).andExpect(status().isOk());
        snapshot(id, serviceKey).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.accessible").value(true)).andExpect(jsonPath("$.lessonVersion").value(2))
                .andExpect(jsonPath("$.title").value("Listening practice")).andExpect(jsonPath("$.topic").value("TRAVEL"))
                .andExpect(jsonPath("$.level").value("BEGINNER"))
                .andExpect(jsonPath("$.questions[0].correctChoice").value("A"));
        unavailable(lesson("CATALOG", "PUBLISHED"));
        unavailable(lesson("PRIVATE", "PUBLISHED"));
        unavailable(UUID.randomUUID());
    }

    @Test
    void internalAccessAndSnapshotMatchSharedGoldenFixtures() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        var savedQuestion = question(1, "Where is the meeting?")
                .put("correctChoice", "D").put("explanation", "Listen for the location.")
                .put("startMs", 100).put("endMs", 200);
        ((ObjectNode) savedQuestion.path("options")).put("D", "Fourth");
        replace(id, teacher, payload(0, List.of(savedQuestion))).andExpect(status().isOk());
        jdbc.update("UPDATE listening_exercise_questions SET question_id = ? WHERE lesson_id = ?",
                UUID.fromString("00000000-0000-4000-8000-000000000001"), id);
        action(id, "publish", 1).andExpect(status().isOk());

        Path fixtures = Path.of("..", "tests", "fixtures", "listening", "internal");
        var access = body(mvc.perform(get(BASE + "/internal/lessons/{id}/access", id)
                .param("userId", other.toString()).header("X-Service-Key", serviceKey)).andExpect(status().isOk()));
        assertThat(access).isEqualTo(JSON.readTree(Files.readString(fixtures.resolve("access.json"))));
        assertThat(body(snapshot(id, serviceKey).andExpect(status().isOk())))
                .isEqualTo(JSON.readTree(Files.readString(fixtures.resolve("exercise-snapshot.json"))));
    }

    @Test
    void successAndErrorPathsDoNotLogQuestionCanaries() throws Exception {
        UUID id = lesson("CATALOG", "PUBLISHED");
        String prompt = "private-question-" + UUID.randomUUID();
        String answer = "private-answer-" + UUID.randomUUID();
        String explanation = "private-explanation-" + UUID.randomUUID();
        var question = question(1, prompt).put("explanation", explanation);
        ((ObjectNode) question.get("options")).put("A", answer);
        Logger logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        Logger mvcLogger = (Logger) LoggerFactory.getLogger(
                "org.springframework.web.servlet.mvc.method.annotation.RequestResponseBodyMethodProcessor");
        Logger jdbcLogger = (Logger) LoggerFactory.getLogger("org.springframework.jdbc.core.StatementCreatorUtils");
        Level previousMvc = mvcLogger.getLevel();
        Level previousJdbc = jdbcLogger.getLevel();
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        mvcLogger.setLevel(Level.DEBUG);
        jdbcLogger.setLevel(Level.TRACE);
        try {
            replace(id, teacher, payload(0, List.of(question))).andExpect(status().isOk());
            snapshot(id, serviceKey).andExpect(status().isOk());
            read(id, teacher).andExpect(status().isOk());
            error(replace(id, teacher, payload(0, List.of(question))), 409, "STALE_VERSION");
            question.put("correctChoice", "D");
            error(replace(id, teacher, payload(1, List.of(question))), 400, INVALID);
            error(replace(id, teacher, payload(1, List.of(question)) + " {"), 400, INVALID);
            jdbc.execute("""
                    ALTER TABLE listening_exercise_questions ADD CONSTRAINT ck_test_reject_second
                    CHECK (position <> 2)
                    """);
            try {
                question.put("correctChoice", "A");
                error(replace(id, teacher, payload(1, List.of(question, question(2, prompt)))),
                        500, "INTERNAL_ERROR");
                assertThat(lessons.findById(id, false).orElseThrow().version()).isEqualTo(1);
                assertThat(lessons.exerciseQuestions(id)).extracting(q -> q.prompt()).containsExactly(prompt);
            } finally {
                jdbc.execute("ALTER TABLE listening_exercise_questions DROP CONSTRAINT ck_test_reject_second");
            }
            assertThat(appender.list).anySatisfy(event -> assertThat(event.getFormattedMessage()).contains("Writing"));
            for (var event : appender.list) {
                assertThat(event.getFormattedMessage()).doesNotContain(prompt, answer, explanation);
                if (event.getThrowableProxy() != null) {
                    assertThat(ThrowableProxyUtil.asString(event.getThrowableProxy()))
                            .doesNotContain(prompt, answer, explanation);
                }
            }
        } finally {
            mvcLogger.setLevel(previousMvc);
            jdbcLogger.setLevel(previousJdbc);
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void publicViewsExposeOnlyExerciseSummaryAndStateRulesApply() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        read(id, teacher).andExpect(status().isOk()).andExpect(jsonPath("$.questions").isEmpty());
        replace(id, teacher, payload(0, List.of(question(1, "Unpublished question")))).andExpect(status().isOk());
        action(id, "publish", 1).andExpect(status().isOk());
        String learner = bearer(other, "LEARNER");
        var detail = body(mvc.perform(get(LESSONS + "/{id}", id).header(HttpHeaders.AUTHORIZATION, learner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.exercises.available").value(true))
                .andExpect(jsonPath("$.exercises.questionCount").value(1)));
        var catalog = body(mvc.perform(get(LESSONS)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].hasExercises").value(true)));
        assertThat(detail.toString()).doesNotContain("Unpublished question", "correctChoice", "explanation");
        assertThat(catalog.toString()).doesNotContain("Unpublished question", "correctChoice", "explanation");
        read(id, teacher).andExpect(status().isOk());
        action(id, "archive", 2).andExpect(status().isOk());
        read(id, teacher).andExpect(status().isOk()).andExpect(jsonPath("$.questions.length()").value(1));
        error(replace(id, teacher, payload(3, List.of())), 409, "INVALID_STATE");
        writes.execute(tx -> moderation.takedown(other, id, 3, ReasonCode.ABUSE, null));
        unavailable(id);
        error(read(id, teacher), 404, "NOT_FOUND");
        error(replace(id, teacher, payload(4, List.of())), 409, "INVALID_STATE");
    }

    @Test
    void softDeleteKeepsTombstoneAndRemovesExercises() throws Exception {
        UUID id = lesson("CATALOG", "PUBLISHED");
        replace(id, teacher, payload(0, List.of(question(1, "Prompt")))).andExpect(status().isOk());
        mvc.perform(delete(LESSONS + "/{id}", id).header(HttpHeaders.AUTHORIZATION, teacher))
                .andExpect(status().isNoContent());
        assertThat(lessons.exerciseQuestionCount(id)).isZero();
        assertThat(lessons.findById(id, false).orElseThrow().status().name()).isEqualTo("DELETED");
        error(read(id, teacher), 404, "NOT_FOUND");
        error(replace(id, teacher, "{"), 404, "NOT_FOUND");
        unavailable(id);
    }

    @Test
    void sharesVersionWithTranscriptMetadataPublishAndEmptyReplacement() throws Exception {
        UUID id = lesson("CATALOG", "DRAFT");
        long version = version(replace(id, teacher, payload(0, List.of(question(1, "Prompt")))));
        version = version(mvc.perform(put(LESSONS + "/{id}/transcript", id)
                .header(HttpHeaders.AUTHORIZATION, teacher).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsBytes(Map.of("version", version, "segments",
                        List.of(Map.of("startMs", 0, "endMs", 10, "text", "Transcript")))))));
        version = version(mvc.perform(put(LESSONS + "/{id}", id).header(HttpHeaders.AUTHORIZATION, teacher)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsBytes(Map.of(
                        "version", version, "title", "Updated title", "topic", "TRAVEL", "level", "BEGINNER")))));
        version = version(action(id, "publish", version));
        assertThat(version).isEqualTo(4);
        assertThat(version(replace(id, teacher, payload(version, List.of()))
                .andExpect(jsonPath("$.questions").isEmpty()))).isEqualTo(5);
        unavailable(id);
        UUID empty = lesson("CATALOG", "DRAFT");
        action(empty, "publish", 0).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.exercises.available").value(false))
                .andExpect(jsonPath("$.exercises.questionCount").value(0));
        mvc.perform(get(LESSONS)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].hasExercises").value(false))
                .andExpect(jsonPath("$.items[1].hasExercises").value(false));
    }

    private void assertConsistentReadDuringWrite(UUID id, boolean internal, int version) throws Exception {
        var barrier = new CyclicBarrier(2);
        repositoryJdbc.afterQuery = sql -> {
            if (sql.startsWith("SELECT * FROM listening_lessons WHERE") && !sql.endsWith("FOR UPDATE")) {
                await(barrier);
                await(barrier);
            }
        };
        try (var pool = Executors.newSingleThreadExecutor()) {
            var reader = pool.submit(() -> body((internal ? snapshot(id, serviceKey) : read(id, teacher))
                    .andExpect(status().isOk())));
            await(barrier);
            replace(id, teacher, payload(version, List.of(question(1, "Version " + (version + 1)))))
                    .andExpect(status().isOk());
            await(barrier);
            var before = reader.get(10, TimeUnit.SECONDS);
            assertThat(before.path(internal ? "lessonVersion" : "version").asInt()).isEqualTo(version);
            assertThat(before.path("questions").get(0).path("prompt").asText()).isEqualTo("Version " + version);
        } finally {
            repositoryJdbc.afterQuery = null;
        }
        assertThat(lessons.findById(id, false).orElseThrow().version()).isEqualTo(version + 1);
        assertThat(lessons.exerciseQuestions(id)).extracting(q -> q.prompt())
                .containsExactly("Version " + (version + 1));
    }

    private MvcResult concurrentPut(CyclicBarrier start, UUID id, String name) throws Exception {
        await(start);
        return replace(id, teacher, payload(0, List.of(question(1, name + " A"), question(2, name + " B"))))
                .andReturn();
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted waiting for concurrent request", e);
        } catch (Exception e) {
            throw new AssertionError("Requests did not reach the transaction barrier", e);
        }
    }

    private UUID lesson(String scope, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO listening_lessons (lesson_id, owner_user_id, scope, status, source_type,
                    youtube_video_id, youtube_embeddable, youtube_embed_checked_at, title, topic, level,
                    rights_confirmed_at, created_at, updated_at, published_at)
                VALUES (?, ?, ?, ?, 'YOUTUBE', 'aBcD_123-Xy', true, now(),
                    'Listening practice', 'TRAVEL', 'BEGINNER', now(), now(), '2020-01-01 UTC',
                    CASE WHEN ? = 'PUBLISHED' THEN now() END)
                """, id, owner, scope, status, status);
        return id;
    }

    private static ObjectNode question(int position, String prompt) {
        var question = JSON.createObjectNode().put("position", position).put("prompt", prompt)
                .put("correctChoice", "A").put("explanation", " ");
        question.putObject("options").put("A", "First").put("B", "Second").put("C", "Third");
        return question;
    }

    private static String payload(long version, List<ObjectNode> questions) {
        return JSON.writeValueAsString(Map.of("version", version, "questions", questions));
    }

    private ResultActions replace(Object id, String token, String payload) throws Exception {
        return replace(id, token, payload.getBytes(StandardCharsets.UTF_8));
    }

    private ResultActions replace(Object id, String token, byte[] payload) throws Exception {
        var request = put(LESSONS + "/{id}/exercises", id).contentType(MediaType.APPLICATION_JSON).content(payload);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        return mvc.perform(request);
    }

    private ResultActions replaceWithoutLength(UUID id, byte[] payload) throws Exception {
        return mvc.perform(context -> {
            var request = new MockHttpServletRequest(context, "PUT", LESSONS + "/" + id + "/exercises") {
                @Override public int getContentLength() { return -1; }
                @Override public long getContentLengthLong() { return -1; }
            };
            request.addHeader(HttpHeaders.AUTHORIZATION, teacher);
            request.addHeader(HttpHeaders.TRANSFER_ENCODING, "chunked");
            request.setContentType(MediaType.APPLICATION_JSON_VALUE);
            request.setContent(payload);
            return request;
        });
    }

    private ResultActions read(UUID id, String token) throws Exception {
        return mvc.perform(get(LESSONS + "/{id}/exercises", id).header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions snapshot(UUID id, String key) throws Exception {
        var request = get(BASE + "/internal/lessons/{id}/exercise-snapshot", id);
        if (key != null) {
            request.header("X-Service-Key", key);
        }
        return mvc.perform(request);
    }

    private void unavailable(UUID id) throws Exception {
        var unavailable = body(snapshot(id, serviceKey).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")));
        assertThat(unavailable).isEqualTo(JSON.readTree("{\"accessible\":false}"));
    }

    private ResultActions action(UUID id, String action, long version) throws Exception {
        return mvc.perform(post(LESSONS + "/{id}/" + action, id).header(HttpHeaders.AUTHORIZATION, teacher)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsBytes(Map.of("version", version))));
    }

    private static ResultActions error(ResultActions result, int statusCode, String code) throws Exception {
        return result.andExpect(status().is(statusCode)).andExpect(jsonPath("$.code").value(code));
    }

    private static JsonNode body(ResultActions result) {
        return JSON.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private static long version(ResultActions result) throws Exception {
        return body(result.andExpect(status().isOk())).path("version").asLong();
    }

    private String bearer(UUID subject, String role) {
        return "Bearer " + auth.issue(subject, role);
    }

    private String signedToken(String role, List<String> permissions, boolean expired) throws Exception {
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString(JSON.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        long now = Instant.now().getEpochSecond();
        String claims = encoder.encodeToString(JSON.writeValueAsBytes(Map.of(
                "iss", "toeic-identity", "aud", "toeic-services", "sub", owner.toString(), "roles", List.of(role),
                "permissions", permissions, "iat", now - 120, "exp", expired ? now - 60 : now + 1800)));
        String input = header + "." + claims;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(jwtKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "Bearer " + input + "." + encoder.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.US_ASCII)));
    }

    private static final class CoordinatedJdbc extends JdbcTemplate {
        private volatile Consumer<String> beforeQuery;
        private volatile Consumer<String> afterQuery;

        private CoordinatedJdbc(DataSource source) {
            super(source);
        }

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
            Consumer<String> before = beforeQuery;
            if (before != null) {
                before.accept(sql);
            }
            List<T> result = super.query(sql, rowMapper, args);
            Consumer<String> callback = afterQuery;
            if (callback != null) {
                callback.accept(sql);
            }
            return result;
        }
    }
}
