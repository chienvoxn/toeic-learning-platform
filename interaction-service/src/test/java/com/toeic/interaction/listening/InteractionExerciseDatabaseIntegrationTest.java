package com.toeic.interaction.listening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.toeic.interaction.InteractionApplication;
import com.toeic.interaction.adapters.security.TokenService;
import com.toeic.interaction.game.core.GameService;
import com.toeic.interaction.game.data.JdbcGameStore;
import com.toeic.interaction.listening.adapters.ContentAccessClient;
import com.toeic.interaction.listening.adapters.ExerciseConfiguration;
import com.toeic.interaction.listening.core.ExerciseService;
import com.toeic.interaction.listening.core.ListeningException;
import com.toeic.interaction.listening.data.JdbcExerciseRepository;
import com.toeic.interaction.listening.entrypoints.ExerciseController;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class InteractionExerciseDatabaseIntegrationTest {
    private static final String BASE = ExerciseController.BASE;
    private static final String VALID = """
            {"answers":[{"position":1,"choice":"A"},{"position":2,"choice":"B"},{"position":3,"choice":"A"}]}
            """;
    private static final String EMPTY = "{\"answers\":[]}";
    private static final String CANARY = "exercise-explanation-canary-10D2";
    private static final String PROMPT = "exercise-question-canary-10D2";
    private static final String KEY = UUID.randomUUID().toString();
    private static final String SECRET = UUID.randomUUID().toString();
    private static final UUID USER_A = UUID.randomUUID();
    private static final UUID USER_B = UUID.randomUUID();
    private static final Instant INITIAL_TIME = Instant.parse("2026-12-01T02:00:00Z");
    private static final MutableClock CLOCK = new MutableClock();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final Map<UUID, String> SNAPSHOTS = new ConcurrentHashMap<>();
    private static final Map<UUID, Boolean> ACCESS = new ConcurrentHashMap<>();
    private static final AtomicInteger CONTENT_CALLS = new AtomicInteger();
    private static volatile String snapshotDefault;
    private static volatile Integer contentStatus;
    private static volatile boolean malformed;
    private static volatile boolean badKey;
    private static volatile boolean slowContent;
    private static volatile boolean oversizeSnapshot;

    private static ConfigurableApplicationContext app;
    private static HttpServer content;
    private static DriverManagerDataSource source;
    private static JdbcTemplate jdbc;
    private static String schema;
    private static String local;
    private static ExerciseService exercises;
    private static String jwtA;
    private static String jwtB;

    @BeforeAll
    static void setUpApp() throws IOException {
        String url = System.getenv("TOEIC_INTERACTION_TEST_DB_URL");
        String user = System.getenv("TOEIC_INTERACTION_TEST_DB_USER");
        String password = System.getenv("TOEIC_INTERACTION_TEST_DB_PASSWORD");
        boolean configured = url != null && !url.isBlank() && user != null && !user.isBlank() && password != null;
        if (Boolean.parseBoolean(System.getenv("LISTENING_REQUIRE_DB_TESTS"))) {
            assertThat(configured).as("Listening requires all TOEIC_INTERACTION_TEST_DB_* variables").isTrue();
        } else {
            assumeTrue(configured, "PostgreSQL fixture is not configured");
        }

        schema = "listening_exercise_" + UUID.randomUUID().toString().replace("-", "");
        String schemaUrl = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        source = new DriverManagerDataSource(schemaUrl, user, password);
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA " + schema);

        content = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        content.createContext("/", InteractionExerciseDatabaseIntegrationTest::contentResponse);
        content.start();
        app = new SpringApplicationBuilder(InteractionApplication.class)
                .initializers(context -> context.getBeanFactory().registerSingleton("testListeningClock", CLOCK))
                .run("--server.port=0", "--server.address=127.0.0.1", "--spring.main.banner-mode=off",
                        "--spring.datasource.url=" + schemaUrl, "--spring.datasource.username=" + user,
                        "--spring.datasource.password=" + password, "--spring.flyway.schemas=" + schema,
                        "--spring.rabbitmq.listener.simple.auto-startup=false", "--spring.rabbitmq.password=unused",
                        "--auth.jwt-secret=" + SECRET, "--services.internal-key=" + KEY,
                        "--content.url=http://127.0.0.1:" + content.getAddress().getPort(),
                        "--listening.exercise.attempts-per-hour=30",
                        "--listening.exercise.max-submitted-per-lesson=50",
                        "--listening.exercise.attempt-ttl-hours=24");
        local = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
        exercises = app.getBean(ExerciseService.class);
        TokenService tokens = app.getBean(TokenService.class);
        jwtA = "Bearer " + tokens.issue(USER_A, "LEARNER");
        jwtB = "Bearer " + tokens.issue(USER_B, "ADMIN");
    }

    @AfterAll
    static void tearDownApp() {
        if (app != null) {
            app.close();
        }
        if (content != null) {
            content.stop(0);
        }
        if (jdbc != null) {
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @BeforeEach
    void resetFixtures() {
        jdbc.execute("TRUNCATE listening_exercise_answers, listening_exercise_attempts, listening_progress, listening_notes");
        jdbc.execute("""
                TRUNCATE game_processed_events, xp_ledger, daily_xp, learner_active_day,
                         learner_game_state, learner_badge, daily_goal_award
                """);
        CLOCK.set(INITIAL_TIME);
        SNAPSHOTS.clear();
        ACCESS.clear();
        CONTENT_CALLS.set(0);
        contentStatus = null;
        malformed = false;
        badKey = false;
        slowContent = false;
        oversizeSnapshot = false;
        snapshotDefault = snapshot(7, "Original title", "BUSINESS", "BEGINNER", "A");
    }

    private static void contentResponse(HttpExchange exchange) throws IOException {
        try (exchange) {
            CONTENT_CALLS.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            String[] segments = path.split("/");
            UUID lesson = UUID.fromString(segments[segments.length - 2]);
            boolean isSnapshot = path.endsWith("/exercise-snapshot");
            if (slowContent) {
                try {
                    Thread.sleep(3_450);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            int status = 200;
            String body;
            if (badKey || !KEY.equals(exchange.getRequestHeaders().getFirst("X-Service-Key"))) {
                status = 403;
                body = "{}";
            } else if (contentStatus != null) {
                status = contentStatus;
                body = "{}";
            } else if (malformed) {
                body = "{canary:" + CANARY;
            } else if (isSnapshot && oversizeSnapshot) {
                body = " ".repeat(512 * 1024) + "{\"accessible\":false}";
            } else if (isSnapshot && exchange.getRequestURI().getRawQuery() == null) {
                body = SNAPSHOTS.getOrDefault(lesson, snapshotDefault);
            } else if (path.endsWith("/access") && exchange.getRequestURI().getRawQuery().startsWith("userId=")) {
                body = "{\"accessible\":" + ACCESS.getOrDefault(lesson, true) + "}";
            } else {
                status = 404;
                body = "{}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, oversizeSnapshot ? 0 : bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private static String snapshot(long version, String title, String topic, String level, String firstChoice) {
        var body = JSON.createObjectNode().put("accessible", true).put("lessonVersion", version).put("title", title);
        if (topic != null) {
            body.put("topic", topic);
        }
        if (level != null) {
            body.put("level", level);
        }
        var questions = body.putArray("questions");
        for (int position = 1; position <= 4; position++) {
            var question = questions.addObject().put("position", position).put("questionId", UUID.randomUUID().toString())
                    .put("prompt", PROMPT).put("correctChoice", position == 1 ? firstChoice : "B")
                    .put("explanation", CANARY);
            var options = question.putObject("options").put("A", "option one").put("B", "option two").put("C", "option three");
            if (position == 4) {
                options.put("D", "option four");
                question.put("startMs", 0).put("endMs", 1000);
            }
        }
        return body.toString();
    }

    private static Reply request(String method, String route, String jwt, String body) throws Exception {
        return request(method, route, jwt, body, false);
    }

    private static Reply request(String method, String route, String jwt, String body, boolean chunked) throws Exception {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        if (chunked) {
            publisher = HttpRequest.BodyPublishers.ofInputStream(
                    () -> new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        }
        var builder = HttpRequest.newBuilder(URI.create(local + route)).timeout(Duration.ofSeconds(20)).method(method, publisher);
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        if (jwt != null) {
            builder.header("Authorization", jwt);
        }
        var response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (URI.create(route).getPath().startsWith(BASE)) {
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        }
        return new Reply(response.statusCode(), JSON.readTree(response.body()),
                response.headers().firstValue("Retry-After").orElse(null), response.body());
    }

    private record Reply(int status, JsonNode json, String retryAfter, String body) {
        Reply expect(int expected) {
            assertThat(status).as("HTTP status").isEqualTo(expected);
            return this;
        }

        void error(int expected, String code) {
            expect(expected);
            assertThat(json.path("code").asText()).isEqualTo(code);
        }

        UUID id() {
            return UUID.fromString(json.path("attemptId").asText());
        }
    }

    private static Reply start(UUID lessonId) throws Exception {
        return start(lessonId, jwtA);
    }

    private static Reply start(UUID lessonId, String jwt) throws Exception {
        return request("POST", BASE + "/lessons/" + lessonId + "/attempts", jwt, null);
    }

    private static Reply detail(UUID attemptId) throws Exception {
        return request("GET", attempt(attemptId), jwtA, null);
    }

    private static Reply submit(UUID attemptId, String answers) throws Exception {
        return request("POST", attempt(attemptId) + "/submit", jwtA, answers);
    }

    private static String attempt(UUID attemptId) {
        return BASE + "/attempts/" + attemptId;
    }

    private static Reply history(String query) throws Exception {
        return request("GET", BASE + "/attempts" + query, jwtA, null);
    }

    private static JsonNode stats() throws Exception {
        return request("GET", BASE + "/stats/me", jwtA, null).expect(200).json();
    }

    private static long count(String suffix, Object... args) {
        return jdbc.queryForObject("SELECT count(*) FROM listening_exercise_attempts " + suffix, Long.class, args);
    }

    private static List<Reply> simultaneous(int count, IntFunction<Callable<Reply>> calls) throws Exception {
        var barrier = new CyclicBarrier(count);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = new ArrayList<java.util.concurrent.Future<Reply>>();
            for (int i = 0; i < count; i++) {
                Callable<Reply> call = calls.apply(i);
                jobs.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return call.call();
                }));
            }
            var replies = new ArrayList<Reply>();
            for (var job : jobs) {
                replies.add(job.get(25, TimeUnit.SECONDS));
            }
            return replies;
        }
    }


    @Test
    void exposesOnlyAllowedFieldsBeforeGradeAndInSubmitSummary() throws Exception {
        UUID lesson = UUID.randomUUID();
        Reply started = start(lesson).expect(201);
        UUID id = started.id();
        for (Reply response : List.of(started, start(lesson).expect(200), detail(id).expect(200))) {
            assertThat(response.json().propertyNames()).containsExactlyInAnyOrder(
                    "attemptId", "status", "expiresAt", "totalQuestions", "questions");
            assertThat(response.json().path("questions").get(0).propertyNames()).containsExactlyInAnyOrder(
                    "position", "prompt", "options", "startMs", "endMs");
            assertThat(response.body()).doesNotContain("correctChoice", "explanation", CANARY);
        }
        Reply invalid = submit(id, "{\"answers\":[{\"position\":1,\"choice\":\"" + CANARY + "\"}]}");
        invalid.error(400, "VALIDATION_FAILED");
        assertThat(invalid.body()).doesNotContain(CANARY, PROMPT, "correctChoice", "explanation");

        Reply submitted = submit(id, VALID).expect(200);
        assertThat(submitted.json().propertyNames()).containsExactlyInAnyOrder(
                "attemptId", "status", "correctCount", "totalQuestions", "scorePercent", "submittedAt");
        assertThat(submitted.body()).doesNotContain(CANARY, PROMPT, "correctChoice", "explanation");
        assertThat(submitted.json().path("correctCount").asInt()).isEqualTo(2);
        assertThat(submitted.json().path("totalQuestions").asInt()).isEqualTo(4);
        assertThat(submitted.json().path("scorePercent").asDouble()).isEqualTo(50.0);
        JsonNode graded = detail(id).expect(200).json();
        assertThat(graded.propertyNames()).containsExactlyInAnyOrder("attemptId", "status", "lessonId", "lessonTitle",
                "startedAt", "submittedAt", "correctCount", "totalQuestions", "scorePercent", "questions");
        JsonNode first = graded.path("questions").get(0);
        assertThat(first.propertyNames()).containsExactlyInAnyOrder("position", "prompt", "options", "startMs", "endMs",
                "chosen", "correctChoice", "isCorrect", "explanation");
        assertThat(first.path("correctChoice").asText()).isEqualTo("A");
        assertThat(first.path("explanation").asText()).isEqualTo(CANARY);
        assertThat(graded.path("questions").get(2).path("isCorrect").asBoolean()).isFalse();
        assertThat(graded.path("questions").get(3).path("chosen").isNull()).isTrue();
        assertThat(graded.path("questions").get(3).path("isCorrect").asBoolean()).isFalse();
    }

    @Test
    void resumesAtQuotaUsingOriginalSnapshotAfterTeacherEdits() throws Exception {
        UUID lesson = UUID.randomUUID();
        UUID id = start(lesson).expect(201).id();
        for (int i = 1; i < 30; i++) {
            start(UUID.randomUUID()).expect(201);
        }
        SNAPSHOTS.put(lesson, snapshot(8, "Changed title", "TRAVEL", "ADVANCED", "C"));
        assertThat(start(lesson).expect(200).id()).isEqualTo(id);
        assertThat(count("WHERE user_id = ?", USER_A)).isEqualTo(30);
        assertThat(submit(id, VALID).expect(200).json().path("correctCount").asInt()).isEqualTo(2);
        JsonNode settled = detail(id).expect(200).json();
        assertThat(settled.path("lessonTitle").asText()).isEqualTo("Original title");
        assertThat(settled.path("questions").get(0).path("correctChoice").asText()).isEqualTo("A");
        assertThat(jdbc.queryForObject("SELECT lesson_version FROM listening_exercise_attempts WHERE attempt_id=?",
                Long.class, id)).isEqualTo(7L);
    }

    @Test
    void rejectsCrossUserAttemptAndPrivateLessonEvenForAdmin() throws Exception {
        UUID published = UUID.randomUUID();
        UUID privateLesson = UUID.randomUUID();
        SNAPSHOTS.put(privateLesson, "{\"accessible\":false}");
        start(privateLesson, jwtB).error(404, "NOT_FOUND");
        UUID id = start(published).expect(201).id();
        CONTENT_CALLS.set(0);
        request("GET", attempt(id), jwtB, null).error(404, "NOT_FOUND");
        request("POST", attempt(id) + "/submit", jwtB, VALID).error(404, "NOT_FOUND");
        assertThat(CONTENT_CALLS.get()).isZero();
        assertThat(count("WHERE user_id = ?", USER_B)).isZero();
        start(published, jwtB).expect(201);
    }

    @Test
    void takedownAndArchiveDenyReadsButPreserveHistoryAndSubmission() throws Exception {
        for (int i = 0; i < 2; i++) {
            UUID lesson = UUID.randomUUID();
            UUID id = start(lesson).expect(201).id();
            SNAPSHOTS.put(lesson, "{\"accessible\":false}");
            ACCESS.put(lesson, false);
            start(lesson).error(404, "NOT_FOUND");
            detail(id).error(404, "NOT_FOUND");
            int calls = CONTENT_CALLS.get();
            assertThat(submit(id, VALID).expect(200).json().path("correctCount").asInt()).isEqualTo(2);
            assertThat(CONTENT_CALLS.get()).isEqualTo(calls);
            detail(id).error(404, "NOT_FOUND");
            assertThat(history("?lessonId=" + lesson).expect(200).json().path("items").get(0)
                    .path("attemptId").asText()).isEqualTo(id.toString());
        }
    }

    @Test
    void dependencyFailuresFailClosedAndDoNotChangeAttempts() throws Exception {
        UUID lesson = UUID.randomUUID();
        UUID id = start(lesson).expect(201).id();
        badKey = true;
        checkDependencyFailure(lesson, id);
        badKey = false;
        contentStatus = 404;
        checkDependencyFailure(lesson, id);
        contentStatus = null;
        malformed = true;
        checkDependencyFailure(lesson, id);
        malformed = false;
        slowContent = true;
        checkDependencyFailure(lesson, id);
        slowContent = false;
        oversizeSnapshot = true;
        start(lesson).error(503, "DEPENDENCY_UNAVAILABLE");
        assertThat(count("")).isEqualTo(1);
        submit(id, VALID).expect(200);
    }

    private static void checkDependencyFailure(UUID lesson, UUID id) throws Exception {
        start(lesson).error(503, "DEPENDENCY_UNAVAILABLE");
        detail(id).error(503, "DEPENDENCY_UNAVAILABLE");
        assertThat(count("")).isEqualTo(1);
    }

    @Test
    void softDeletionAndMalformedAccessibleSnapshotsHaveDistinctErrors() throws Exception {
        UUID lesson = UUID.randomUUID();
        for (String payload : List.of("{}", "{\"accessible\":false,\"questions\":[]}", "{\"accessible\":1}",
                "{\"accessible\":true}", "{\"accessible\":true,\"lessonVersion\":1,\"title\":\"Lesson\",\"questions\":[]}")) {
            SNAPSHOTS.put(lesson, payload);
            start(lesson).error(503, "DEPENDENCY_UNAVAILABLE");
        }
        String valid = snapshot(1, "Lesson", null, null, "A");
        for (String invalid : List.of(valid.replace("\"position\":2", "\"position\":1"),
                valid.replace("\"correctChoice\":\"A\"", "\"correctChoice\":\"D\""),
                valid.replace("\"endMs\":1000", "\"endMs\":43200001"), valid + "{}")) {
            SNAPSHOTS.put(lesson, invalid);
            start(lesson).error(503, "DEPENDENCY_UNAVAILABLE");
        }
        SNAPSHOTS.put(lesson, "{\"accessible\":false}");
        start(lesson).error(404, "NOT_FOUND");
        assertThat(count("")).isZero();
    }

    @Test
    void deletedQuestionSetDoesNotBlockExistingSubmittedDetail() throws Exception {
        UUID lesson = UUID.randomUUID();
        UUID id = start(lesson).expect(201).id();
        submit(id, VALID).expect(200);
        SNAPSHOTS.put(lesson, "{\"accessible\":false}");
        assertThat(detail(id).expect(200).json().path("questions").get(0).path("correctChoice").asText()).isEqualTo("A");
        start(lesson).error(404, "NOT_FOUND");
    }

    @Test
    void contentDisabledKeepsLocalExercisesAndExistingProgressAvailable() throws Exception {
        UUID lesson = UUID.randomUUID();
        UUID id = start(lesson).expect(201).id();
        String progress = ExerciseController.BASE.replace("/exercises", "/progress");
        String progressBody = "{\"lastPositionMs\":100,\"maxPositionMs\":100,\"playbackRate\":1,\"ended\":false}";
        request("PUT", progress + "/" + lesson, jwtA, progressBody).expect(200);
        contentStatus = 404;
        start(lesson).error(503, "DEPENDENCY_UNAVAILABLE");
        detail(id).error(503, "DEPENDENCY_UNAVAILABLE");
        int calls = CONTENT_CALLS.get();
        submit(id, VALID).expect(200);
        assertThat(history("").expect(200).json().path("total").asInt()).isEqualTo(1);
        assertThat(stats().path("attemptCount").asInt()).isEqualTo(1);
        assertThat(request("GET", progress + "/me", jwtA, null).expect(200).json().path("total").asInt()).isEqualTo(1);
        assertThat(CONTENT_CALLS.get()).isEqualTo(calls);
        request("PUT", progress + "/" + lesson, jwtA, progressBody).error(503, "DEPENDENCY_UNAVAILABLE");
        String notes = BASE.replace("/exercises", "/lessons/") + lesson + "/notes";
        request("POST", notes, jwtA, "{\"positionMs\":100,\"body\":\"Test note\"}").error(503, "DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void hourlyRateLimitUsesStrictWindowAndRoundsRetryAfterUp() throws Exception {
        start(UUID.randomUUID()).expect(201);
        CLOCK.set(INITIAL_TIME.plusMillis(1_250));
        for (int i = 1; i < 30; i++) {
            UUID id = start(UUID.randomUUID()).expect(201).id();
            if (i % 2 == 0) {
                submit(id, EMPTY).expect(200);
            }
        }
        CLOCK.set(INITIAL_TIME.plusSeconds(3599).plusMillis(100));
        Reply blocked = start(UUID.randomUUID());
        blocked.error(429, "RATE_LIMITED");
        assertThat(blocked.retryAfter()).isEqualTo("1");
        CLOCK.set(INITIAL_TIME.plusSeconds(3590).plusMillis(400));
        blocked = start(UUID.randomUUID());
        blocked.error(429, "RATE_LIMITED");
        assertThat(blocked.retryAfter()).isEqualTo("10");
        CLOCK.set(INITIAL_TIME.plusSeconds(3600));
        start(UUID.randomUUID()).expect(201);
        assertThat(count("")).isEqualTo(31);
    }

    @Test
    void concurrentStartsResumeOneAttempt() throws Exception {
        UUID lesson = UUID.randomUUID();
        List<Reply> replies = simultaneous(8, index -> () -> start(lesson));
        assertThat(replies.stream().map(Reply::id).distinct()).hasSize(1);
        assertThat(replies.stream().filter(reply -> reply.status() == 201)).hasSize(1);
        assertThat(replies.stream().filter(reply -> reply.status() == 200)).hasSize(7);
        assertThat(count("WHERE status='IN_PROGRESS'")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_exercise_answers", Integer.class)).isEqualTo(4);
    }

    @Test
    void concurrentStartsAcrossLessonsDoNotExceedHourlyLimit() throws Exception {
        for (int i = 0; i < 27; i++) {
            start(UUID.randomUUID()).expect(201);
        }
        List<Reply> replies = simultaneous(10, index -> () -> start(UUID.randomUUID()));
        assertThat(replies.stream().filter(reply -> reply.status() == 201)).hasSize(3);
        assertThat(replies.stream().filter(reply -> reply.status() == 429)).hasSize(7);
        replies.stream().filter(reply -> reply.status() == 429).forEach(reply -> {
            reply.error(429, "RATE_LIMITED");
            assertThat(reply.retryAfter()).isEqualTo("3600");
        });
        assertThat(count("WHERE user_id=?", USER_A)).isEqualTo(30);
    }

    @Test
    void concurrentEqualSubmissionsGradeOnceAndCompareNormalizedChoices() throws Exception {
        UUID id = start(UUID.randomUUID()).expect(201).id();
        String reordered = """
                {"answers":[{"position":4,"choice":null},{"position":3,"choice":"A"},
                {"position":2,"choice":"B"},{"position":1,"choice":"A"}]}
                """;
        List<Reply> replies = simultaneous(8, index -> () -> submit(id, index % 2 == 0 ? VALID : reordered));
        JsonNode first = replies.getFirst().expect(200).json();
        replies.forEach(reply -> assertThat(reply.expect(200).json()).isEqualTo(first));
        assertThat(jdbc.queryForObject("SELECT correct_count FROM listening_exercise_attempts WHERE attempt_id=?",
                Integer.class, id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_exercise_answers WHERE attempt_id=? AND is_correct",
                Integer.class, id)).isEqualTo(2);
        submit(id, EMPTY).error(409, "ALREADY_SUBMITTED");
    }

    @Test
    void concurrentDifferentSubmissionsHaveOneWinner() throws Exception {
        UUID id = start(UUID.randomUUID()).expect(201).id();
        List<Reply> replies = simultaneous(2, index -> () -> submit(id, index == 0 ? VALID : EMPTY));
        assertThat(replies.stream().map(Reply::status)).containsExactlyInAnyOrder(200, 409);
        replies.stream().filter(reply -> reply.status() == 409).findFirst().orElseThrow().error(409, "ALREADY_SUBMITTED");
        JsonNode stored = detail(id).expect(200).json();
        Reply winner = replies.stream().filter(reply -> reply.status() == 200).findFirst().orElseThrow();
        assertThat(stored.path("correctCount")).isEqualTo(winner.json().path("correctCount"));
        assertThat(stored.path("submittedAt")).isEqualTo(winner.json().path("submittedAt"));
    }

    @Test
    void submissionRetainsFiftyAndDeletesOldestWithAnswers() throws Exception {
        UUID lesson = UUID.randomUUID();
        UUID oldest = start(lesson).expect(201).id();
        submit(oldest, EMPTY).expect(200);
        for (int i = 1; i <= 50; i++) {
            CLOCK.set(INITIAL_TIME.plusSeconds(i * 120L));
            UUID id = start(lesson).expect(201).id();
            submit(id, VALID).expect(200);
        }
        assertThat(count("WHERE lesson_id=? AND status='SUBMITTED'", lesson)).isEqualTo(50);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_exercise_answers", Integer.class)).isEqualTo(200);
        detail(oldest).error(404, "NOT_FOUND");
        assertThat(stats().path("attemptCount").asInt()).isEqualTo(50);
        assertThat(stats().path("averageScorePercent").asDouble()).isEqualTo(50.0);
    }

    @Test
    void retentionAtHourlyLimitKeepsRecentStartsWhenSubmittedTimestampsTie() throws Exception {
        UUID lesson = UUID.randomUUID();
        try (var context = settingsContext(2, 2, 24)) {
            context.refresh();
            var service = context.getBean(ExerciseService.class);
            UUID older = service.start(USER_A, lesson).attempt().attemptId();
            CLOCK.set(INITIAL_TIME.plus(Duration.ofHours(1)));
            service.submit(USER_A, older, List::of);
            UUID recentFirst = service.start(USER_A, lesson).attempt().attemptId();
            service.submit(USER_A, recentFirst, List::of);
            UUID recentSecond = service.start(USER_A, lesson).attempt().attemptId();
            service.submit(USER_A, recentSecond, List::of);

            assertThat(ids(history("").expect(200).json().path("items"))).containsExactly(recentSecond, recentFirst);
            assertThatThrownBy(() -> service.start(USER_A, lesson))
                    .isInstanceOfSatisfying(ListeningException.class, error -> {
                        assertThat(error.code()).isEqualTo("RATE_LIMITED");
                        assertThat(error.retryAfter()).isEqualTo(3600L);
                    });
            assertThat(count("WHERE attempt_id=?", older)).isZero();
        }
    }


    @Test
    void rejectsSubmitAfterExpiryEvenWhenTransactionBeganBeforeCutoff() throws Exception {
        UUID id = start(UUID.randomUUID()).expect(201).id();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor(); Connection blocker = source.getConnection()) {
            blocker.setAutoCommit(false);
            int blockerPid;
            try (var statement = blocker.prepareStatement("""
                    SELECT pg_backend_pid() FROM listening_exercise_attempts WHERE attempt_id=? FOR UPDATE
                    """)) {
                statement.setObject(1, id);
                try (var locked = statement.executeQuery()) {
                    assertThat(locked.next()).isTrue();
                    blockerPid = locked.getInt(1);
                }
            }
            CLOCK.set(INITIAL_TIME.plusSeconds(86_399));
            var barrier = new CyclicBarrier(2);
            var pending = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return submit(id, VALID);
            });
            try {
                barrier.await(5, TimeUnit.SECONDS);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                boolean waiting = false;
                while (System.nanoTime() < deadline && !waiting) {
                    waiting = Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
                            """, Boolean.class, blockerPid));
                    if (!waiting) {
                        Thread.sleep(20);
                    }
                }
                assertThat(waiting).as("submit waited for the held attempt row before expiry").isTrue();
                CLOCK.set(INITIAL_TIME.plusSeconds(86_400));
            } finally {
                blocker.commit();
            }
            pending.get(10, TimeUnit.SECONDS).error(409, "ATTEMPT_EXPIRED");
        }
        detail(id).error(409, "ATTEMPT_EXPIRED");
        assertThat(count("WHERE attempt_id=? AND status='IN_PROGRESS' AND submitted_at IS NULL", id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_exercise_answers WHERE is_correct IS NOT NULL",
                Integer.class)).isZero();
    }

    @Test
    void replacementRacesWithExpiredSubmitAndCleanup() throws Exception {
        UUID lesson = UUID.randomUUID();
        UUID original = start(lesson).expect(201).id();
        UUID kept = start(UUID.randomUUID()).expect(201).id();
        submit(kept, VALID).expect(200);
        CLOCK.set(INITIAL_TIME.plus(Duration.ofHours(24)));
        List<Reply> replies = simultaneous(3, index -> () -> switch (index) {
            case 0 -> start(lesson);
            case 1 -> submit(original, VALID);
            default -> {
                exercises.cleanup();
                yield new Reply(204, null, null, "");
            }
        });
        UUID replacement = replies.get(0).expect(201).id();
        replies.get(1).error(409, "ATTEMPT_EXPIRED");
        assertThat(replacement).isNotEqualTo(original);
        assertThat(count("WHERE attempt_id=? AND status='EXPIRED'", original)).isEqualTo(1);
        assertThat(count("WHERE attempt_id=? AND status='IN_PROGRESS'", replacement)).isEqualTo(1);
        assertThat(count("WHERE attempt_id=? AND status='SUBMITTED' AND correct_count=2", kept)).isEqualTo(1);
        detail(original).error(409, "ATTEMPT_EXPIRED");
        CLOCK.set(INITIAL_TIME.plus(Duration.ofDays(8)).plusMillis(1));
        exercises.cleanup();
        detail(original).error(404, "NOT_FOUND");
        submit(original, VALID).error(404, "NOT_FOUND");
        detail(kept).expect(200);
    }

    @Test
    void rateLimitedReplacementStillCommitsExpiry() throws Exception {
        UUID lesson = UUID.randomUUID();
        UUID id = start(lesson).expect(201).id();
        jdbc.update("UPDATE listening_exercise_attempts SET expires_at=started_at + interval '1 minute' WHERE attempt_id=?", id);
        for (int i = 1; i < 30; i++) {
            start(UUID.randomUUID()).expect(201);
        }
        CLOCK.set(INITIAL_TIME.plusSeconds(60));
        Reply blocked = start(lesson);
        blocked.error(429, "RATE_LIMITED");
        assertThat(blocked.retryAfter()).isEqualTo("3540");
        assertThat(count("WHERE attempt_id=? AND status='EXPIRED'", id)).isEqualTo(1);
        assertThat(count("WHERE lesson_id=?", lesson)).isEqualTo(1);
        CLOCK.set(INITIAL_TIME.plusSeconds(3600));
        assertThat(start(lesson).expect(201).id()).isNotEqualTo(id);
    }

    @Test
    void cleanupHonorsBatchCapAndConcurrentRunsAreIdempotent() throws Exception {
        UUID kept = start(UUID.randomUUID()).expect(201).id();
        submit(kept, VALID).expect(200);
        UUID expiresNow = start(UUID.randomUUID()).expect(201).id();
        UUID boundary = start(UUID.randomUUID()).expect(201).id();
        jdbc.update("""
                UPDATE listening_exercise_attempts
                SET status='EXPIRED', started_at=started_at - interval '7 days',
                    expires_at=expires_at - interval '7 days' WHERE attempt_id=?
                """, boundary);
        jdbc.update("""
                INSERT INTO listening_exercise_attempts
                (attempt_id,user_id,lesson_id,lesson_version,lesson_title,status,total_questions,started_at,expires_at)
                SELECT gen_random_uuid(), ?, gen_random_uuid(), 0, 'Old lesson', 'EXPIRED', 1,
                       ?::timestamptz - interval '10 days', ?::timestamptz - interval '9 days'
                FROM generate_series(1, 10001)
                """, USER_A, INITIAL_TIME.toString(), INITIAL_TIME.toString());
        CLOCK.set(INITIAL_TIME.plus(Duration.ofDays(1)));
        exercises.cleanup();
        assertThat(count("WHERE lesson_title='Old lesson'")).isEqualTo(1);
        simultaneous(2, index -> () -> {
            exercises.cleanup();
            return new Reply(204, null, null, "");
        });
        assertThat(count("WHERE lesson_title='Old lesson'")).isZero();
        assertThat(count("WHERE attempt_id=? AND status='EXPIRED'", expiresNow)).isEqualTo(1);
        assertThat(count("WHERE attempt_id=? AND status='EXPIRED'", boundary)).isEqualTo(1);
        assertThat(count("WHERE attempt_id=? AND status='SUBMITTED'", kept)).isEqualTo(1);
        CLOCK.set(CLOCK.instant().plusMillis(1));
        exercises.cleanup();
        detail(boundary).error(404, "NOT_FOUND");
        assertThat(count("WHERE attempt_id=? AND status='EXPIRED'", expiresNow)).isEqualTo(1);
    }

    @Test
    void submitUsesRequiredErrorPrecedenceIncludingActualChunkedByteLength() throws Exception {
        UUID id = start(UUID.randomUUID()).expect(201).id();
        String path = attempt(id) + "/submit";
        String oversized = " ".repeat(16 * 1024 + 1);
        request("POST", BASE + "/attempts/not-a-uuid/submit", null, oversized, true).error(401, "UNAUTHORIZED");
        request("POST", BASE + "/attempts/not-a-uuid/submit", jwtA, oversized, true).error(400, "VALIDATION_FAILED");
        request("POST", path, jwtB, oversized, true).error(404, "NOT_FOUND");
        submit(UUID.randomUUID(), "{").error(404, "NOT_FOUND");
        request("POST", path, jwtA, oversized).error(413, "PAYLOAD_TOO_LARGE");
        request("POST", path, jwtA, oversized, true).error(413, "PAYLOAD_TOO_LARGE");
        String multibyte = "{\"answers\":[],\"padding\":\"" + "ằ".repeat(6000) + "\"}";
        request("POST", path, jwtA, multibyte, true).error(413, "PAYLOAD_TOO_LARGE");

        List<String> structural = List.of("", "{", "{}", "{\"answers\":null}", "{\"answers\":{}}",
                "{\"answers\":[null]}", "{\"answers\":[{\"position\":1.0,\"choice\":\"A\"}]}",
                "{\"answers\":[{\"position\":1,\"choice\":1}]}", "{\"answers\":[{\"position\":1}]}");
        List<String> semantic = List.of(answer("0", "A"), answer("5", "A"), answer("999999999999999999999", "A"),
                answer("1", "E"), answer("1", "D"),
                "{\"answers\":[{\"position\":1,\"choice\":null},{\"position\":1,\"choice\":\"A\"}]}");
        for (String body : structural) {
            submit(id, body).error(400, "VALIDATION_FAILED");
        }
        for (String body : semantic) {
            submit(id, body).error(400, "VALIDATION_FAILED");
        }
        UUID completed = start(UUID.randomUUID()).expect(201).id();
        submit(completed, answer("4", "D")).expect(200);
        for (String body : semantic) {
            submit(completed, body).error(400, "VALIDATION_FAILED");
        }
        CLOCK.set(INITIAL_TIME.plus(Duration.ofHours(24)));
        request("POST", path, jwtA, oversized, true).error(413, "PAYLOAD_TOO_LARGE");
        for (String body : structural) {
            submit(id, body).error(400, "VALIDATION_FAILED");
        }
        for (String body : semantic) {
            submit(id, body).error(409, "ATTEMPT_EXPIRED");
        }
        submit(id, EMPTY).error(409, "ATTEMPT_EXPIRED");
        exercises.cleanup();
        submit(id, EMPTY).error(409, "ATTEMPT_EXPIRED");
    }

    private static String answer(String position, String choice) {
        return "{\"answers\":[{\"position\":" + position + ",\"choice\":\"" + choice + "\"}]}";
    }

    @Test
    void databaseRejectsInvalidAttemptsAndAnswerRows() throws Exception {
        UUID id = start(UUID.randomUUID()).expect(201).id();
        String attemptColumns = """
                INSERT INTO listening_exercise_attempts
                (attempt_id,user_id,lesson_id,lesson_version,lesson_title,status,total_questions,
                 correct_count,started_at,expires_at,submitted_at)
                VALUES (?, ?, ?, 0, 'Lesson', ?, 1, ?, ?::timestamptz, ?::timestamptz, ?::timestamptz)
                """;
        String started = INITIAL_TIME.toString();
        String expires = INITIAL_TIME.plusSeconds(10).toString();
        for (String status : List.of("IN_PROGRESS", "EXPIRED")) {
            for (Object[] contributions : List.of(new Object[] {0, null}, new Object[] {null, started})) {
                assertThatThrownBy(() -> jdbc.update(attemptColumns, UUID.randomUUID(), USER_A, UUID.randomUUID(),
                        status, contributions[0], started, expires, contributions[1]))
                        .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_attempt_submitted");
            }
        }
        for (String submitted : List.of(INITIAL_TIME.minusSeconds(1).toString(), expires,
                INITIAL_TIME.plusSeconds(11).toString())) {
            assertThatThrownBy(() -> jdbc.update(attemptColumns, UUID.randomUUID(), USER_A, UUID.randomUUID(),
                    "SUBMITTED", 0, started, expires, submitted))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_attempt_submitted");
        }
        assertThatThrownBy(() -> jdbc.update(attemptColumns, UUID.randomUUID(), USER_A, UUID.randomUUID(),
                "SUBMITTED", 0, started, expires, null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_attempt_submitted");
        assertThatThrownBy(() -> jdbc.update(attemptColumns, UUID.randomUUID(), USER_A, UUID.randomUUID(),
                "SUBMITTED", 2, started, expires, started))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_attempt_count");

        String answerInsert = """
                INSERT INTO listening_exercise_answers (attempt_id,position,question_id,prompt,option_a,option_b,
                    option_c,correct_choice,start_ms,end_ms,chosen_choice,is_correct)
                VALUES (?,5,?,'Prompt','One','Two','Three',?,?,?,?,?)
                """;
        Object[][] invalidAnswers = {
            {"D", null, null, null, null, "ck_answer_correct_exists"},
            {"A", null, null, "D", null, "ck_answer_chosen_exists"},
            {"A", 0, null, null, null, "ck_answer_window"},
            {"A", 0, 43_200_001, null, null, "ck_answer_window"},
            {"A", null, null, "B", true, "ck_answer_graded"},
            {"A", null, null, null, true, "ck_answer_graded"}
        };
        for (Object[] bad : invalidAnswers) {
            assertThatThrownBy(() -> jdbc.update(answerInsert, id, UUID.randomUUID(), bad[0], bad[1], bad[2], bad[3], bad[4]))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining((String) bad[5]);
        }
        assertThat(count("")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_exercise_answers", Integer.class)).isEqualTo(4);
    }

    @Test
    void rollsBackStartAndGradingWhenAnswerBatchFailsWithoutLeakingDetails() throws Exception {
        var root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        root.addAppender(appender);
        try {
            UUID lesson = UUID.randomUUID();
            jdbc.execute("ALTER TABLE listening_exercise_answers ADD CONSTRAINT fixture_start CHECK (position <> 2)");
            try {
                Reply failure = start(lesson);
                failure.error(500, "INTERNAL_ERROR");
                assertThat(failure.body()).doesNotContain(CANARY, PROMPT, "fixture_start", "stack", "trace", "path");
                assertThat(count("")).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_exercise_answers", Integer.class)).isZero();
            } finally {
                jdbc.execute("ALTER TABLE listening_exercise_answers DROP CONSTRAINT fixture_start");
            }

            UUID id = start(lesson).expect(201).id();
            jdbc.execute("""
                    ALTER TABLE listening_exercise_answers ADD CONSTRAINT fixture_submit
                    CHECK (position <> 2 OR is_correct IS NULL)
                    """);
            try {
                submit(id, VALID).error(500, "INTERNAL_ERROR");
                assertThat(count("WHERE attempt_id=? AND status='IN_PROGRESS' AND correct_count IS NULL", id)).isEqualTo(1);
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM listening_exercise_answers WHERE attempt_id=? AND is_correct IS NULL
                        """, Integer.class, id)).isEqualTo(4);
            } finally {
                jdbc.execute("ALTER TABLE listening_exercise_answers DROP CONSTRAINT fixture_submit");
            }

            submit(id, VALID).expect(200);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM listening_exercise_answers WHERE attempt_id=? AND is_correct
                    """, Integer.class, id)).isEqualTo(2);
            assertThat(count("WHERE attempt_id=? AND correct_count=2 AND total_questions=4", id)).isEqualTo(1);
            detail(id).expect(200);
            malformed = true;
            start(UUID.randomUUID()).error(503, "DEPENDENCY_UNAVAILABLE");
            String logs = appender.list.stream()
                    .map(event -> event.getFormattedMessage() + (event.getThrowableProxy() == null
                            ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy())))
                    .reduce("", (left, right) -> left + "\n" + right);
            assertThat(logs).contains("Unexpected listening endpoint error", "Content exercise snapshot check failed")
                    .doesNotContain(CANARY, PROMPT, "correctChoice", "explanation");
        } finally {
            root.detachAppender(appender);
            appender.stop();
        }
    }


    @Test
    void statisticsUseOnlyRetainedSubmittedRowsAndNewestLessonTitle() throws Exception {
        UUID lesson = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID first = start(lesson).expect(201).id();
        submit(first, VALID).expect(200);
        CLOCK.set(INITIAL_TIME.plusSeconds(1));
        SNAPSHOTS.put(lesson, snapshot(8, "Renamed\ntitle", "BUSINESS", "BEGINNER", "A"));
        UUID second = start(lesson).expect(201).id();
        submit(second, answer("1", "A")).expect(200);
        CLOCK.set(INITIAL_TIME.plusSeconds(2));
        SNAPSHOTS.put(other, snapshot(9, "No metadata", null, null, "A"));
        UUID third = start(other).expect(201).id();
        submit(third, EMPTY).expect(200);
        start(UUID.randomUUID()).expect(201);
        UUID ignored = start(other, jwtB).expect(201).id();
        request("POST", attempt(ignored) + "/submit", jwtB, VALID).expect(200);

        JsonNode data = stats();
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("scope", "attemptCount", "lessonsPracticed",
                "averageScorePercent", "trend", "bestByLesson", "byTopic", "byLevel");
        assertThat(data.path("attemptCount").asInt()).isEqualTo(3);
        assertThat(data.path("lessonsPracticed").asInt()).isEqualTo(2);
        assertThat(data.path("averageScorePercent").asDouble()).isEqualTo(25.0);
        assertThat(ids(data.path("trend"))).containsExactly(first, second, third);
        var best = data.path("bestByLesson").get(0);
        assertThat(best.path("lessonId").asText()).isEqualTo(lesson.toString());
        assertThat(best.path("lessonTitle").asText()).isEqualTo("Renamed\ntitle");
        assertThat(best.path("bestScorePercent").asDouble()).isEqualTo(50.0);
        assertThat(best.path("retainedAttempts").asInt()).isEqualTo(2);
        var byTopic = data.path("byTopic");
        assertThat(byTopic.get(0).path("topic").asText()).isEqualTo("BUSINESS");
        assertThat(byTopic.get(0).path("attemptCount").asInt()).isEqualTo(2);
        assertThat(byTopic.get(0).path("averageScorePercent").asDouble()).isEqualTo(37.5);
        assertThat(byTopic.get(1).path("topic").asText()).isEqualTo("UNSPECIFIED");
        var byLevel = data.path("byLevel");
        assertThat(byLevel.get(0).path("level").asText()).isEqualTo("BEGINNER");
        assertThat(byLevel.get(1).path("level").asText()).isEqualTo("UNSPECIFIED");
    }

    @Test
    void emptyStatsAndNonDefaultScopeReportEffectiveRetention() throws Exception {
        JsonNode empty = stats();
        assertThat(empty.path("scope").path("retainedAttemptsOnly").asBoolean()).isTrue();
        assertThat(empty.path("scope").path("maxSubmittedPerLesson").asInt()).isEqualTo(50);
        assertThat(empty.path("attemptCount").asInt()).isZero();
        assertThat(empty.path("lessonsPracticed").asInt()).isZero();
        assertThat(empty.path("averageScorePercent").isNull()).isTrue();
        for (String field : List.of("trend", "bestByLesson", "byTopic", "byLevel")) {
            assertThat(empty.path(field).isArray()).isTrue();
            assertThat(empty.path(field).size()).isZero();
        }
        try (var context = settingsContext(2, 3, 1)) {
            context.refresh();
            assertThat(context.getBean(ExerciseService.class).statistics(USER_A).scope().maxSubmittedPerLesson())
                    .isEqualTo(3);
        }
    }

    @Test
    void historyPaginatesWithUuidTieBreakAndStatisticsLimitTrendAndBest() throws Exception {
        List<UUID> submitted = new ArrayList<>();
        UUID firstLesson = UUID.randomUUID();
        for (int i = 0; i < 23; i++) {
            UUID id = start(i < 5 ? firstLesson : UUID.randomUUID()).expect(201).id();
            submit(id, EMPTY).expect(200);
            submitted.add(id);
        }
        start(firstLesson).expect(201);
        List<UUID> newest = submitted.stream().sorted(java.util.Comparator.comparing(UUID::toString).reversed()).toList();
        assertThat(ids(history("").expect(200).json().path("items"))).containsExactlyElementsOf(newest.subList(0, 20));
        var second = history("?page=1").expect(200).json();
        assertThat(ids(second.path("items"))).containsExactlyElementsOf(newest.subList(20, 23));
        assertThat(second.path("total").asInt()).isEqualTo(23);
        assertThat(second.path("size").asInt()).isEqualTo(20);
        assertThat(second.path("page").asInt()).isEqualTo(1);
        var empty = history("?page=2").expect(200).json();
        assertThat(empty.path("items").size()).isZero();
        assertThat(empty.path("total").asInt()).isEqualTo(23);
        assertThat(history("?lessonId=" + firstLesson).expect(200).json().path("total").asInt()).isEqualTo(5);
        history("?lessonId=not-a-uuid").error(400, "VALIDATION_FAILED");
        history("?page=-1").error(400, "VALIDATION_FAILED");
        history("?page=bad").error(400, "VALIDATION_FAILED");
        var statistics = stats();
        assertThat(ids(statistics.path("trend"))).containsExactlyElementsOf(newest.subList(0, 20).reversed());
        assertThat(statistics.path("bestByLesson").size()).isEqualTo(10);
    }

    private static List<UUID> ids(JsonNode items) {
        List<UUID> result = new ArrayList<>();
        items.forEach(item -> result.add(UUID.fromString(item.path("attemptId").asText())));
        return result;
    }

    @Test
    void invalidSettingsPreventSpringContextStartup() {
        for (int[] invalid : List.of(new int[] {0, 50, 24}, new int[] {30, 0, 24}, new int[] {30, 50, -1},
                new int[] {31, 30, 24})) {
            try (var context = settingsContext(invalid[0], invalid[1], invalid[2])) {
                assertThatThrownBy(context::refresh).hasRootCauseInstanceOf(IllegalArgumentException.class)
                        .hasStackTraceContaining("Listening exercise");
            }
        }
    }

    private static AnnotationConfigApplicationContext settingsContext(int hourly, int retention, int ttl) {
        var context = new AnnotationConfigApplicationContext();
        TestPropertyValues.of("listening.exercise.attempts-per-hour=" + hourly,
                "listening.exercise.max-submitted-per-lesson=" + retention,
                "listening.exercise.attempt-ttl-hours=" + ttl).applyTo(context);
        context.register(ExerciseConfiguration.class);
        context.getBeanFactory().registerSingleton("testListeningClock", CLOCK);
        context.registerBean(JdbcExerciseRepository.class,
                () -> new JdbcExerciseRepository(jdbc, new GameService(new JdbcGameStore(jdbc), CLOCK)));
        context.registerBean(PlatformTransactionManager.class, () -> new JdbcTransactionManager(source));
        context.registerBean(ContentAccessClient.class, () -> new ContentAccessClient(JSON,
                "http://127.0.0.1:" + content.getAddress().getPort(), KEY, Duration.ofSeconds(2), Duration.ofSeconds(3)));
        return context;
    }

    @Test
    void gameFailureRollsBackGradingAndRetryAwardsExactlyOnce() throws Exception {
        UUID attemptId = start(UUID.randomUUID()).expect(201).id();
        jdbc.execute("ALTER TABLE learner_game_state ADD CONSTRAINT test_reject_game_xp CHECK (total_xp = 0)");
        try {
            submit(attemptId, VALID).error(500, "INTERNAL_ERROR");
            assertThat(jdbc.queryForObject("SELECT status FROM listening_exercise_attempts WHERE attempt_id = ?",
                    String.class, attemptId)).isEqualTo("IN_PROGRESS");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_exercise_answers WHERE is_correct IS NOT NULL",
                    Long.class)).isZero();
            for (String table : List.of("game_processed_events", "xp_ledger", "daily_xp", "learner_active_day")) {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class)).isZero();
            }
        } finally {
            jdbc.execute("ALTER TABLE learner_game_state DROP CONSTRAINT test_reject_game_xp");
        }
        submit(attemptId, VALID).expect(200);
        submit(attemptId, VALID).expect(200);
        assertThat(jdbc.queryForList("SELECT xp_awarded FROM xp_ledger", Integer.class)).containsExactly(20);
    }

    @Test
    void gradingCommitFailureRollsBackAnAlreadyWrittenReward() throws Exception {
        UUID attemptId = start(UUID.randomUUID()).expect(201).id();
        jdbc.execute("""
                CREATE FUNCTION fail_grading_commit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'test deferred grading failure';
                END;
                $$
                """);
        jdbc.execute("""
                CREATE CONSTRAINT TRIGGER test_grading_commit
                AFTER UPDATE ON listening_exercise_attempts DEFERRABLE INITIALLY DEFERRED
                FOR EACH ROW WHEN (NEW.status = 'SUBMITTED') EXECUTE FUNCTION fail_grading_commit()
                """);
        try {
            submit(attemptId, VALID).error(500, "INTERNAL_ERROR");
            assertThat(jdbc.queryForObject("SELECT status FROM listening_exercise_attempts WHERE attempt_id = ?",
                    String.class, attemptId)).isEqualTo("IN_PROGRESS");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM xp_ledger", Long.class)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER test_grading_commit ON listening_exercise_attempts");
            jdbc.execute("DROP FUNCTION fail_grading_commit()");
        }
        submit(attemptId, VALID).expect(200);
        assertThat(jdbc.queryForList("SELECT xp_awarded FROM xp_ledger", Integer.class)).containsExactly(20);
    }

    @Test
    void gameApiUsesJwtSubjectForReadAndGoal() throws Exception {
        String game = "/api/v1/interactions/game";
        UUID attemptId = start(UUID.randomUUID()).expect(201).id();
        submit(attemptId, VALID).expect(200);
        request("GET", game + "/me", null, null).error(401, "UNAUTHORIZED");
        request("PUT", game + "/me/goal", expiredJwt(), "{").error(401, "UNAUTHORIZED");
        request("GET", game + "/me/ledger?size=101", jwtA, null).error(400, "VALIDATION_FAILED");
        assertThat(request("GET", game + "/me?learnerId=" + USER_A, jwtB, null)
                .expect(200).json().path("totalXp").asInt()).isZero();
        assertThat(request("GET", game + "/me/ledger", jwtB, null).expect(200).json().path("items").size()).isZero();
        request("PUT", game + "/me/goal", jwtB,
                "{\"dailyGoalXp\":100,\"learnerId\":\"" + USER_A + "\"}").error(400, "VALIDATION_FAILED");
        request("PUT", game + "/me/goal?learnerId=" + USER_A, jwtB, "{\"dailyGoalXp\":100}").expect(200);
        assertThat(request("GET", game + "/me", jwtA, null).expect(200).json().path("dailyGoalXp").asInt())
                .isEqualTo(50);
        assertThat(request("GET", game + "/me", jwtB, null).expect(200).json().path("dailyGoalXp").asInt())
                .isEqualTo(100);
        assertThat(request("GET", game + "/badges", jwtA, null).expect(200).json().size()).isEqualTo(11);
    }

    @Test
    void allExerciseResponsesIncludingAuthenticationAndRoutingAreNoStore() throws Exception {
        UUID lesson = UUID.randomUUID();
        UUID id = start(lesson).expect(201).id();
        request("GET", BASE + "/attempts?page=invalid", null, null).error(401, "UNAUTHORIZED");
        request("GET", BASE + "/stats/me", "Bearer invalid", null).error(401, "UNAUTHORIZED");
        request("GET", BASE + "/attempts/not-a-uuid", null, null).error(401, "UNAUTHORIZED");
        request("POST", BASE + "/lessons/not-a-uuid/attempts", null, null).error(401, "UNAUTHORIZED");
        request("POST", attempt(id) + "/submit", expiredJwt(), "{").error(401, "UNAUTHORIZED");
        request("GET", BASE + "/missing", jwtA, null).error(404, "NOT_FOUND");
        request("DELETE", attempt(id), jwtA, null).error(405, "METHOD_NOT_ALLOWED");
        request("GET", attempt(id).replace("/exercises", "/%65xercises"), jwtA, null).expect(200);
        detail(id).expect(200);
        submit(id, EMPTY).expect(200);
        history("").expect(200);
        stats();
    }

    @Test
    void writeEndpointsRequireInteractionWritePermission() throws Exception {
        String readOnlyJwt = jwtWithoutWritePermission();
        CONTENT_CALLS.set(0);
        request("POST", BASE + "/lessons/" + UUID.randomUUID() + "/attempts", readOnlyJwt, null)
                .error(403, "FORBIDDEN");
        assertThat(CONTENT_CALLS.get()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_exercise_attempts", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_exercise_answers", Integer.class)).isZero();

        UUID attemptId = start(UUID.randomUUID()).expect(201).id();
        CONTENT_CALLS.set(0);
        request("POST", attempt(attemptId) + "/submit", readOnlyJwt, VALID)
                .error(403, "FORBIDDEN");
        assertThat(CONTENT_CALLS.get()).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM listening_exercise_attempts WHERE status='IN_PROGRESS'", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM listening_exercise_answers WHERE is_correct IS NOT NULL", Integer.class))
                .isZero();

        submit(attemptId, VALID).expect(200);
    }

    @Test
    void writeEndpointsEnforceOrderBeforePermission() throws Exception {
        String readOnlyJwt = jwtWithoutWritePermission();

        // start: 401 -> 400 (bad lessonId UUID) -> 403 (missing interaction:write)
        request("POST", BASE + "/lessons/not-a-uuid/attempts", readOnlyJwt, null)
                .error(400, "VALIDATION_FAILED");
        request("POST", BASE + "/lessons/" + UUID.randomUUID() + "/attempts", readOnlyJwt, null)
                .error(403, "FORBIDDEN");

        // submit: 401 -> 400 (bad attemptId UUID) -> 404 (missing or other user's attempt) -> 403 (missing interaction:write)
        request("POST", BASE + "/attempts/not-a-uuid/submit", readOnlyJwt, VALID)
                .error(400, "VALIDATION_FAILED");
        request("POST", attempt(UUID.randomUUID()) + "/submit", readOnlyJwt, VALID)
                .error(404, "NOT_FOUND");

        UUID attemptOfUserB = request("POST", BASE + "/lessons/" + UUID.randomUUID() + "/attempts", jwtB, null)
                .expect(201).id();
        request("POST", attempt(attemptOfUserB) + "/submit", readOnlyJwt, VALID)
                .error(404, "NOT_FOUND");

        UUID attemptOfUserA = start(UUID.randomUUID()).expect(201).id();
        request("POST", attempt(attemptOfUserA) + "/submit", readOnlyJwt, VALID)
                .error(403, "FORBIDDEN");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM listening_exercise_attempts WHERE attempt_id = ? AND status = 'IN_PROGRESS'",
                Long.class, attemptOfUserA))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM listening_exercise_answers WHERE attempt_id = ? AND is_correct IS NOT NULL",
                Integer.class, attemptOfUserA))
                .isZero();
    }

    private static String expiredJwt() throws Exception {
        return signedJwt(0, 1);
    }

    private static String jwtWithoutWritePermission() throws Exception {
        Instant now = Instant.now();
        return signedJwt(now.getEpochSecond(), now.plusSeconds(3600).getEpochSecond());
    }

    private static String signedJwt(long iat, long exp) throws Exception {
        String[] token = jwtA.substring(7).split("\\.");
        var encoder = Base64.getUrlEncoder().withoutPadding();
        var claims = JSON.createObjectNode()
                .put("iss", "toeic-identity").put("aud", "toeic-services")
                .put("sub", USER_A.toString()).put("role", "LEARNER")
                .put("iat", iat).put("exp", exp);
        String unsigned = token[0] + "." + encoder.encodeToString(JSON.writeValueAsBytes(claims));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "Bearer " + unsigned + "." + encoder.encodeToString(mac.doFinal(
                unsigned.getBytes(StandardCharsets.US_ASCII)));
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> time;
        private final ZoneId zone;

        MutableClock() {
            this(new AtomicReference<>(INITIAL_TIME), ZoneOffset.UTC);
        }

        private MutableClock(AtomicReference<Instant> time, ZoneId zone) {
            this.time = time;
            this.zone = zone;
        }

        void set(Instant instant) { time.set(instant); }

        @Override public Instant instant() { return time.get(); }
        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId zone) { return new MutableClock(time, zone); }
    }
}
