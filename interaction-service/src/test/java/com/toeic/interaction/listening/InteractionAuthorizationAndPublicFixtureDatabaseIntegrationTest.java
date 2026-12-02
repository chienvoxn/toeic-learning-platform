package com.toeic.interaction.listening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.toeic.interaction.InteractionApplication;
import com.toeic.interaction.listening.entrypoints.ExerciseController;
import com.toeic.interaction.listening.entrypoints.ListeningController;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class InteractionAuthorizationAndPublicFixtureDatabaseIntegrationTest {
    private static final String LISTENING_BASE = ListeningController.BASE;
    private static final String EXERCISE_BASE = ExerciseController.BASE;
    private static final String KEY = UUID.randomUUID().toString();
    private static final String SECRET = UUID.randomUUID().toString();
    private static final String CANARY_EXPLANATION = "public-fixture-explanation-canary";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final Map<UUID, Boolean> ACCESS = new ConcurrentHashMap<>();
    private static final Map<UUID, String> SNAPSHOTS = new ConcurrentHashMap<>();

    private static volatile Integer contentStatus;
    private static ConfigurableApplicationContext app;
    private static HttpServer content;
    private static JdbcTemplate jdbc;
    private static String schema;
    private static String local;

    private static final UUID USER_A = UUID.randomUUID();
    private static final UUID USER_LEARNER = UUID.randomUUID();
    private static final UUID USER_TEACHER_OWNER = UUID.randomUUID();
    private static final UUID USER_TEACHER_OTHER = UUID.randomUUID();
    private static final UUID USER_ADMIN_OWNER = UUID.randomUUID();
    private static final UUID USER_ADMIN_OTHER = UUID.randomUUID();

    private static String jwtA;
    private static String jwtLearner;
    private static String jwtLearnerNoWrite;
    private static String jwtTeacherOwner;
    private static String jwtTeacherOther;
    private static String jwtAdminOwner;
    private static String jwtAdminOther;
    private static String jwtExpired;

    @BeforeAll
    static void start() throws Exception {
        String url = System.getenv("TOEIC_INTERACTION_TEST_DB_URL");
        String user = System.getenv("TOEIC_INTERACTION_TEST_DB_USER");
        String password = System.getenv("TOEIC_INTERACTION_TEST_DB_PASSWORD");
        boolean configured = url != null && !url.isBlank() && user != null && !user.isBlank() && password != null;
        if (Boolean.parseBoolean(System.getenv("LISTENING_REQUIRE_DB_TESTS"))) {
            assertThat(configured).as("Listening requires all TOEIC_INTERACTION_TEST_DB_* variables").isTrue();
        } else {
            assumeTrue(configured, "PostgreSQL fixture is not configured");
        }

        schema = "listening_auth_" + UUID.randomUUID().toString().replace("-", "");
        DriverManagerDataSource source = new DriverManagerDataSource(url, user, password);
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA " + schema);

        content = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        content.createContext("/", InteractionAuthorizationAndPublicFixtureDatabaseIntegrationTest::handleContent);
        content.start();

        String schemaUrl = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        app = new SpringApplicationBuilder(InteractionApplication.class).run(
                "--server.port=0",
                "--server.address=127.0.0.1",
                "--spring.main.banner-mode=off",
                "--spring.datasource.url=" + schemaUrl,
                "--spring.datasource.username=" + user,
                "--spring.datasource.password=" + password,
                "--spring.flyway.schemas=" + schema,
                "--spring.rabbitmq.listener.simple.auto-startup=false",
                "--spring.rabbitmq.password=unused",
                "--auth.jwt-secret=" + SECRET,
                "--services.internal-key=" + KEY,
                "--content.url=http://127.0.0.1:" + content.getAddress().getPort(),
                "--listening.exercise.attempts-per-hour=30",
                "--listening.exercise.max-submitted-per-lesson=50",
                "--listening.exercise.attempt-ttl-hours=24");

        int port = app.getEnvironment().getProperty("local.server.port", Integer.class);
        local = "http://127.0.0.1:" + port;

        com.toeic.interaction.adapters.security.TokenService tokens = app.getBean(com.toeic.interaction.adapters.security.TokenService.class);
        jwtA = tokens.issue(USER_A, "LEARNER");
        jwtLearner = tokens.issue(USER_LEARNER, "LEARNER");
        jwtLearnerNoWrite = tokens.issue(USER_LEARNER, "READONLY");
        jwtTeacherOwner = tokens.issue(USER_TEACHER_OWNER, "TEACHER");
        jwtTeacherOther = tokens.issue(USER_TEACHER_OTHER, "TEACHER");
        jwtAdminOwner = tokens.issue(USER_ADMIN_OWNER, "ADMIN");
        jwtAdminOther = tokens.issue(USER_ADMIN_OTHER, "ADMIN");
        jwtExpired = token(USER_A, "LEARNER", List.of("interaction:read", "interaction:write"), -60);
    }

    @AfterAll
    static void stop() {
        if (app != null) {
            app.close();
        }
        if (content != null) {
            content.stop(0);
        }
        if (jdbc != null && schema != null) {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @BeforeEach
    void reset() {
        ACCESS.clear();
        SNAPSHOTS.clear();
        contentStatus = null;
        jdbc.execute("TRUNCATE TABLE " + schema + ".listening_exercise_answers, "
                + schema + ".listening_exercise_attempts, "
                + schema + ".listening_notes, "
                + schema + ".listening_progress CASCADE");
    }

    @Test
    void quyen13_ownProgressAndNotesMatrixAcrossRolesAndDeniedWritesLeaveDbUnchanged() throws Exception {
        UUID accessibleLesson = UUID.randomUUID();
        UUID deniedLesson = UUID.randomUUID();
        ACCESS.put(accessibleLesson, true);
        ACCESS.put(deniedLesson, false);

        // Anonymous -> 401
        assertThat(send("PUT", LISTENING_BASE + "/progress/" + accessibleLesson, null, "{\"lastPositionMs\":100,\"durationMs\":1000,\"playbackRate\":1.0}").statusCode()).isEqualTo(401);
        assertThat(send("GET", LISTENING_BASE + "/progress/" + accessibleLesson, jwtExpired, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", LISTENING_BASE + "/progress/me", null, null).statusCode()).isEqualTo(401);
        assertThat(send("POST", LISTENING_BASE + "/lessons/" + accessibleLesson + "/notes", null, "{\"positionMs\":100,\"body\":\"n\"}").statusCode()).isEqualTo(401);

        // Invalid UUID -> 400
        assertThat(send("PUT", LISTENING_BASE + "/progress/not-a-uuid", jwtLearner, "{\"lastPositionMs\":100,\"durationMs\":1000,\"playbackRate\":1.0}").statusCode()).isEqualTo(400);

        // Accessible lesson allowed for Learner, Teacher (owner/other), Admin
        for (String jwt : List.of(jwtLearner, jwtTeacherOwner, jwtTeacherOther, jwtAdminOwner)) {
            assertThat(send("PUT", LISTENING_BASE + "/progress/" + accessibleLesson, jwt, "{\"lastPositionMs\":100,\"durationMs\":1000,\"playbackRate\":1.0}").statusCode()).isEqualTo(200);
            assertThat(send("GET", LISTENING_BASE + "/progress/" + accessibleLesson, jwt, null).statusCode()).isEqualTo(200);
            HttpResponse<String> created = send("POST", LISTENING_BASE + "/lessons/" + accessibleLesson + "/notes", jwt, "{\"positionMs\":100,\"body\":\"note\"}");
            assertThat(created.statusCode()).isEqualTo(201);
            String noteId = JSON.readTree(created.body()).get("noteId").asText();
            assertThat(send("GET", LISTENING_BASE + "/lessons/" + accessibleLesson + "/notes", jwt, null).statusCode()).isEqualTo(200);
            assertThat(send("PUT", LISTENING_BASE + "/notes/" + noteId, jwt, "{\"positionMs\":200,\"body\":\"updated\",\"version\":0}").statusCode()).isEqualTo(200);
            assertThat(send("DELETE", LISTENING_BASE + "/notes/" + noteId, jwt, null).statusCode()).isEqualTo(204);
        }

        int progressBeforeDenied = countRows("listening_progress");
        int notesBeforeDenied = countRows("listening_notes");

        // Inaccessible lesson -> 404 across roles and DB unchanged
        for (String jwt : List.of(jwtLearner, jwtTeacherOwner, jwtTeacherOther, jwtAdminOwner)) {
            assertThat(send("PUT", LISTENING_BASE + "/progress/" + deniedLesson, jwt, "{\"lastPositionMs\":100,\"durationMs\":1000,\"playbackRate\":1.0}").statusCode()).isEqualTo(404);
            assertThat(send("GET", LISTENING_BASE + "/progress/" + deniedLesson, jwt, null).statusCode()).isEqualTo(404);
            assertThat(send("GET", LISTENING_BASE + "/lessons/" + deniedLesson + "/notes", jwt, null).statusCode()).isEqualTo(404);
            assertThat(send("POST", LISTENING_BASE + "/lessons/" + deniedLesson + "/notes", jwt, "{\"positionMs\":100,\"body\":\"denied\"}").statusCode()).isEqualTo(404);
        }
        assertThat(countRows("listening_progress")).isEqualTo(progressBeforeDenied);
        assertThat(countRows("listening_notes")).isEqualTo(notesBeforeDenied);
    }

    @Test
    void quyen14_otherUsersProgressAndNotesReturn404AcrossAllRolesWithoutDbMutation() throws Exception {
        UUID lessonId = UUID.randomUUID();
        ACCESS.put(lessonId, true);

        assertThat(send("PUT", LISTENING_BASE + "/progress/" + lessonId, jwtA, "{\"lastPositionMs\":300,\"durationMs\":1000,\"playbackRate\":1.0}").statusCode()).isEqualTo(200);
        HttpResponse<String> created = send("POST", LISTENING_BASE + "/lessons/" + lessonId + "/notes", jwtA, "{\"positionMs\":300,\"body\":\"owner-note\"}");
        assertThat(created.statusCode()).isEqualTo(201);
        String noteIdOfA = JSON.readTree(created.body()).get("noteId").asText();

        assertThat(send("PUT", LISTENING_BASE + "/notes/" + noteIdOfA, null, "{\"positionMs\":1,\"body\":\"x\",\"version\":0}").statusCode()).isEqualTo(401);
        assertThat(send("DELETE", LISTENING_BASE + "/notes/" + noteIdOfA, null, null).statusCode()).isEqualTo(401);

        for (String otherJwt : List.of(jwtLearner, jwtTeacherOwner, jwtTeacherOther, jwtAdminOwner, jwtAdminOther)) {
            assertThat(send("GET", LISTENING_BASE + "/progress/" + lessonId, otherJwt, null).statusCode()).isEqualTo(404);
            HttpResponse<String> notesList = send("GET", LISTENING_BASE + "/lessons/" + lessonId + "/notes", otherJwt, null);
            assertThat(notesList.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(notesList.body())).isEmpty();
            assertThat(send("PUT", LISTENING_BASE + "/notes/" + noteIdOfA, otherJwt, "{\"positionMs\":1,\"body\":\"hack\",\"version\":0}").statusCode()).isEqualTo(404);
            assertThat(send("DELETE", LISTENING_BASE + "/notes/" + noteIdOfA, otherJwt, null).statusCode()).isEqualTo(404);
        }

        String contentInDb = jdbc.queryForObject("SELECT body FROM " + schema + ".listening_notes WHERE note_id = ?", String.class, UUID.fromString(noteIdOfA));
        assertThat(contentInDb).isEqualTo("owner-note");
    }

    @Test
    void quyen02_ownExerciseAttemptsMatrixAndErrorPrecedence401Then400Then404Then403() throws Exception {
        UUID lessonId = UUID.randomUUID();
        UUID missingLessonId = UUID.randomUUID();
        ACCESS.put(lessonId, true);
        ACCESS.put(missingLessonId, false);
        SNAPSHOTS.put(lessonId, validSnapshot());

        // 401 before 400/404/403
        assertThat(send("POST", EXERCISE_BASE + "/lessons/not-a-uuid/attempts", null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", EXERCISE_BASE + "/attempts/not-a-uuid", jwtExpired, null).statusCode()).isEqualTo(401);
        assertThat(send("POST", EXERCISE_BASE + "/attempts/not-a-uuid/submit", null, "{}").statusCode()).isEqualTo(401);

        // 400 for invalid UUID when authenticated
        assertThat(send("POST", EXERCISE_BASE + "/lessons/not-a-uuid/attempts", jwtLearnerNoWrite, null).statusCode()).isEqualTo(400);
        assertThat(send("GET", EXERCISE_BASE + "/attempts/not-a-uuid", jwtLearner, null).statusCode()).isEqualTo(400);
        assertThat(send("POST", EXERCISE_BASE + "/attempts/not-a-uuid/submit", jwtLearnerNoWrite, "{}").statusCode()).isEqualTo(400);

        // 200/201 across Learner, Teacher owner/other, Admin owner/other
        for (String jwt : List.of(jwtLearner, jwtTeacherOwner, jwtTeacherOther, jwtAdminOwner, jwtAdminOther)) {
            HttpResponse<String> started = send("POST", EXERCISE_BASE + "/lessons/" + lessonId + "/attempts", jwt, null);
            assertThat(started.statusCode()).isIn(200, 201);
            String attemptId = JSON.readTree(started.body()).get("attemptId").asText();
            assertThat(send("GET", EXERCISE_BASE + "/attempts/" + attemptId, jwt, null).statusCode()).isEqualTo(200);
            HttpResponse<String> submitted = send("POST", EXERCISE_BASE + "/attempts/" + attemptId + "/submit", jwt, "{\"answers\":[{\"position\":1,\"choice\":\"A\"}]}");
            assertThat(submitted.statusCode()).isEqualTo(200);
        }

        // 404 for inaccessible lesson
        assertThat(send("POST", EXERCISE_BASE + "/lessons/" + missingLessonId + "/attempts", jwtLearner, null).statusCode()).isEqualTo(404);
    }

    @Test
    void quyen03_otherUsersAttemptsReturn404AcrossAllRolesWithoutDbMutation() throws Exception {
        UUID lessonId = UUID.randomUUID();
        ACCESS.put(lessonId, true);
        SNAPSHOTS.put(lessonId, validSnapshot());

        HttpResponse<String> started = send("POST", EXERCISE_BASE + "/lessons/" + lessonId + "/attempts", jwtA, null);
        assertThat(started.statusCode()).isIn(200, 201);
        String attemptIdOfA = JSON.readTree(started.body()).get("attemptId").asText();

        assertThat(send("GET", EXERCISE_BASE + "/attempts/" + attemptIdOfA, null, null).statusCode()).isEqualTo(401);
        assertThat(send("POST", EXERCISE_BASE + "/attempts/" + attemptIdOfA + "/submit", null, "{\"answers\":[{\"position\":1,\"choice\":\"A\"}]}").statusCode()).isEqualTo(401);

        for (String otherJwt : List.of(jwtLearner, jwtTeacherOwner, jwtTeacherOther, jwtAdminOwner, jwtAdminOther)) {
            assertThat(send("GET", EXERCISE_BASE + "/attempts/" + attemptIdOfA, otherJwt, null).statusCode()).isEqualTo(404);
            assertThat(send("POST", EXERCISE_BASE + "/attempts/" + attemptIdOfA + "/submit", otherJwt, "{\"answers\":[{\"position\":1,\"choice\":\"A\"}]}").statusCode()).isEqualTo(404);
        }

        String statusInDb = jdbc.queryForObject("SELECT status FROM " + schema + ".listening_exercise_attempts WHERE attempt_id = ?", String.class, UUID.fromString(attemptIdOfA));
        assertThat(statusInDb).isEqualTo("IN_PROGRESS");
    }

    @Test
    void quyen04_ownExerciseHistoryAndStatsAcrossRolesAndIsolatedByUser() throws Exception {
        UUID lessonId = UUID.randomUUID();
        ACCESS.put(lessonId, true);
        SNAPSHOTS.put(lessonId, validSnapshot());

        assertThat(send("GET", EXERCISE_BASE + "/attempts", null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", EXERCISE_BASE + "/stats/me", null, null).statusCode()).isEqualTo(401);

        // User A submits an attempt
        HttpResponse<String> started = send("POST", EXERCISE_BASE + "/lessons/" + lessonId + "/attempts", jwtA, null);
        String attemptId = JSON.readTree(started.body()).get("attemptId").asText();
        assertThat(send("POST", EXERCISE_BASE + "/attempts/" + attemptId + "/submit", jwtA, "{\"answers\":[{\"position\":1,\"choice\":\"A\"}]}").statusCode()).isEqualTo(200);

        for (String otherJwt : List.of(jwtLearner, jwtTeacherOwner, jwtTeacherOther, jwtAdminOwner, jwtAdminOther)) {
            HttpResponse<String> history = send("GET", EXERCISE_BASE + "/attempts", otherJwt, null);
            assertThat(history.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(history.body()).get("items")).isEmpty();

            HttpResponse<String> stats = send("GET", EXERCISE_BASE + "/stats/me", otherJwt, null);
            assertThat(stats.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(stats.body()).get("averageScorePercent").isNull()).isTrue();
        }
    }

    @Test
    void publicFixturesMatchLiveHttpEntrypointSchemaAndHidePreGradeAnswers() throws Exception {
        UUID lessonId = UUID.randomUUID();
        ACCESS.put(lessonId, true);
        SNAPSHOTS.put(lessonId, validSnapshot());

        HttpResponse<String> startRes = send("POST", EXERCISE_BASE + "/lessons/" + lessonId + "/attempts", jwtA, null);
        assertThat(startRes.statusCode()).isIn(200, 201);
        assertThat(startRes.body()).doesNotContain("correctChoice").doesNotContain("explanation").doesNotContain(CANARY_EXPLANATION);
        JsonNode liveInProgress = JSON.readTree(startRes.body());
        String attemptId = liveInProgress.get("attemptId").asText();

        HttpResponse<String> submitRes = send("POST", EXERCISE_BASE + "/attempts/" + attemptId + "/submit", jwtA, "{\"answers\":[{\"position\":1,\"choice\":\"A\"}]}");
        assertThat(submitRes.statusCode()).isEqualTo(200);
        assertThat(submitRes.body()).doesNotContain("correctChoice").doesNotContain("explanation").doesNotContain(CANARY_EXPLANATION);
        JsonNode liveSubmitSummary = JSON.readTree(submitRes.body());

        HttpResponse<String> detailRes = send("GET", EXERCISE_BASE + "/attempts/" + attemptId, jwtA, null);
        assertThat(detailRes.statusCode()).isEqualTo(200);
        JsonNode liveSubmittedDetail = JSON.readTree(detailRes.body());

        HttpResponse<String> err401 = send("GET", EXERCISE_BASE + "/attempts/" + attemptId, null, null);
        assertThat(err401.statusCode()).isEqualTo(401);

        HttpResponse<String> err404 = send("GET", EXERCISE_BASE + "/attempts/" + UUID.randomUUID(), jwtA, null);
        assertThat(err404.statusCode()).isEqualTo(404);

        contentStatus = 500;
        HttpResponse<String> err503 = send("POST", EXERCISE_BASE + "/lessons/" + lessonId + "/attempts", jwtA, null);
        assertThat(err503.statusCode()).isEqualTo(503);

        Path fixtureDir = Path.of("..", "tests", "fixtures", "listening", "public");
        if (!Files.isDirectory(fixtureDir)) {
            fixtureDir = Path.of("tests", "fixtures", "listening", "public");
        }
        assertThat(fixtureDir).isDirectory();

        assertSameSchema(liveInProgress, JSON.readTree(Files.readString(fixtureDir.resolve("attempt-in-progress.json"))));
        assertSameSchema(liveSubmitSummary, JSON.readTree(Files.readString(fixtureDir.resolve("attempt-submit-summary.json"))));
        assertSameSchema(liveSubmittedDetail, JSON.readTree(Files.readString(fixtureDir.resolve("attempt-submitted-detail.json"))));
        assertSameSchema(JSON.readTree(err401.body()), JSON.readTree(Files.readString(fixtureDir.resolve("error-401.json"))));
        assertSameSchema(JSON.readTree(err404.body()), JSON.readTree(Files.readString(fixtureDir.resolve("error-404.json"))));
        assertSameSchema(JSON.readTree(err503.body()), JSON.readTree(Files.readString(fixtureDir.resolve("error-503.json"))));
    }

    private static void assertSameSchema(JsonNode actual, JsonNode expected) {
        assertThat(actual.getNodeType()).isEqualTo(expected.getNodeType());
        if (expected.isObject()) {
            Set<String> expectedFields = new java.util.TreeSet<>(expected.propertyNames());
            Set<String> actualFields = new java.util.TreeSet<>(actual.propertyNames());
            assertThat(actualFields).isEqualTo(expectedFields);
            for (String field : expectedFields) {
                if (!expected.get(field).isNull() && !actual.get(field).isNull()) {
                    assertSameSchema(actual.get(field), expected.get(field));
                }
            }
        } else if (expected.isArray() && !expected.isEmpty() && !actual.isEmpty()) {
            assertSameSchema(actual.get(0), expected.get(0));
        }
    }

    private static int countRows(String table) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + schema + "." + table, Integer.class);
        return count == null ? 0 : count;
    }

    private static HttpResponse<String> send(String method, String path, String jwt, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(local + path));
        if (jwt != null) {
            builder.header("Authorization", "Bearer " + jwt);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else if ("POST".equals(method) || "PUT".equals(method)) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void handleContent(HttpExchange exchange) throws IOException {
        String key = exchange.getRequestHeaders().getFirst("X-Service-Key");
        if (!KEY.equals(key)) {
            respond(exchange, 403, "{}");
            return;
        }
        if (contentStatus != null) {
            respond(exchange, contentStatus, "{}");
            return;
        }
        String path = exchange.getRequestURI().getPath();
        String[] parts = path.split("/");
        UUID lessonId = UUID.fromString(parts[parts.length - 2]);
        boolean accessible = ACCESS.getOrDefault(lessonId, false);
        if (path.endsWith("/access")) {
            respond(exchange, 200, "{\"accessible\":" + accessible + ",\"scope\":\"CATALOG\",\"status\":\"PUBLISHED\"}");
        } else if (path.endsWith("/exercise-snapshot")) {
            if (!accessible) {
                respond(exchange, 200, "{\"accessible\":false}");
            } else {
                respond(exchange, 200, SNAPSHOTS.getOrDefault(lessonId, validSnapshot()));
            }
        } else {
            respond(exchange, 404, "{}");
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String validSnapshot() {
        return """
                {
                  "accessible": true,
                  "lessonVersion": 1,
                  "title": "Public Fixture Lesson",
                  "topic": "TRAVEL",
                  "level": "BEGINNER",
                  "questions": [
                    {
                      "questionId": "00000000-0000-4000-8000-000000000001",
                      "position": 1,
                      "prompt": "Where is the meeting?",
                      "options": {"A": "First", "B": "Second", "C": "Third", "D": "Fourth"},
                      "correctChoice": "A",
                      "explanation": "%s",
                      "startMs": 100,
                      "endMs": 200
                    }
                  ]
                }
                """.formatted(CANARY_EXPLANATION);
    }

    private static String token(UUID userId, String role, List<String> permissions, long ttlSeconds) throws Exception {
        long now = Instant.now().getEpochSecond();
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payloadJson = JSON.writeValueAsString(Map.of(
                "sub", userId.toString(),
                "role", role,
                "permissions", permissions,
                "iat", now,
                "exp", now + ttlSeconds));
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String signingInput = header + "." + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        return signingInput + "." + sig;
    }
}
