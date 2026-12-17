package com.toeic.assessment.entrypoints;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.toeic.assessment.adapters.messaging.OutboxPublisher;
import com.toeic.assessment.adapters.security.TokenService;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "auth.jwt-secret=attempt-media-test-signing-key-32-chars",
        "services.internal-key=assessment-media-test-key",
        "spring.rabbitmq.password=unused-in-attempt-media-test"
})
class AttemptMediaDatabaseIT {
    private static final UUID QUIZ = UUID.randomUUID();
    private static final UUID QUESTION = UUID.randomUUID();
    private static final UUID EXAM = UUID.randomUUID();
    private static final UUID REVISION = UUID.randomUUID();
    private static final UUID GROUP = UUID.randomUUID();
    private static final UUID MEDIA = UUID.randomUUID();
    private static final UUID READING = UUID.randomUUID();
    private static final String EXAM_ROOT = "/ms/v1/contents/quizzes/internal/";
    private static volatile boolean incompleteExam;
    private static final String BASE = "/ms/v1/attempts";
    private static final String KEY = "assessment-media-test-key";
    private static final String STORED_AUDIO = "/ms/v1/contents/media/listening.mp3";
    private static final String STORED_IMAGE = "/ms/v1/contents/media/photo.png";
    private static final String M4 = "/ms/v1/contents/quizzes/internal/media/";
    private static final String PRIVATE = "private, no-store";
    private static final List<Call> CALLS = new CopyOnWriteArrayList<>();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpServer STUB = startStub();
    private static volatile boolean premium;
    private static volatile String plan;
    private static volatile int upstreamStatus;

    @Autowired WebApplicationContext context;
    @Autowired TokenService tokens;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean OutboxPublisher publisher;
    private MockMvc mvc;
    private String owner;

    private record Call(String path, String method, String range, String ifRange, String serviceKey) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TOEIC_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv("TOEIC_TEST_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("TOEIC_TEST_DB_PASSWORD"));
        registry.add("services.content-url", AttemptMediaDatabaseIT::stubUrl);
        registry.add("services.membership-url", AttemptMediaDatabaseIT::stubUrl);
    }

    @AfterAll
    static void closeStub() {
        STUB.stop(0);
    }

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        owner = bearer();
        premium = false;
        incompleteExam = false;
        plan = "FREE";
        upstreamStatus = 200;
        CALLS.clear();
    }

    @Test
    void persistsOwnerProgressAndRejectsWritesAfterGrading() throws Exception {
        String media = startAudio();
        UUID id = UUID.fromString(media.split("/")[4]);
        String body = """
                {"currentPosition":1,"elapsedSeconds":0,"clientRevision":1}
                """;
        String progress = BASE + "/" + id + "/progress";
        mvc.perform(put(progress).header("Authorization", bearer())
                        .contentType("application/json").content(body))
                .andExpect(status().isNotFound());
        mvc.perform(put(progress).header("Authorization", owner)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientRevision").value(1));
        var attempt = getAttempt(id);
        assertThat(attempt.at("/progress")).isEqualTo(JSON.readTree(body));
        assertThat(attempt.at("/questions/0/correctChoice").isNull()).isTrue();
        assertThat(attempt.at("/resumable").asBoolean()).isTrue();

        mvc.perform(post(BASE + "/" + id + "/submit").header("Authorization", owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("GRADED"));
        mvc.perform(put(progress).header("Authorization", owner)
                        .contentType("application/json").content(body))
                .andExpect(status().isConflict());
    }

    @Test
    void ownerGetsFullPartialUnsatisfiableAndHeadResponsesWithPrivateHeaders() throws Exception {
        String media = startAudio();
        var full = mvc.perform(get(media).header("Authorization", owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", PRIVATE))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", "inline"))
                .andExpect(header().string("Content-Type", "audio/mpeg"))
                .andExpect(header().string("Accept-Ranges", "bytes"))
                .andExpect(header().string("ETag", "\"fixture\""))
                .andReturn().getResponse();
        assertThat(full.getContentAsString()).isEqualTo("abcd");

        mvc.perform(get(media).header("Authorization", owner)
                        .header("Range", "bytes=1-2").header("If-Range", "\"fixture\""))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 1-2/4"))
                .andExpect(header().string("Content-Length", "2"))
                .andExpect(content().string("bc"));
        mvc.perform(head(media).header("Authorization", owner).header("Range", "bytes=1-2"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Length", "2"))
                .andExpect(content().string(""));
        mvc.perform(get(media).header("Authorization", owner).header("Range", "bytes=9-"))
                .andExpect(status().isRequestedRangeNotSatisfiable())
                .andExpect(header().string("Content-Range", "bytes */4"));

        assertThat(CALLS).containsExactly(
                new Call(M4 + "listening.mp3", "GET", null, null, KEY),
                new Call(M4 + "listening.mp3", "GET", "bytes=1-2", "\"fixture\"", KEY),
                new Call(M4 + "listening.mp3", "HEAD", "bytes=1-2", null, KEY),
                new Call(M4 + "listening.mp3", "GET", "bytes=9-", null, KEY));
    }

    @Test
    void missingJwtAndForeignOrUnknownResourcesNeverReachContent() throws Exception {
        String media = startAudio();
        mvc.perform(get(media)).andExpect(status().isUnauthorized());
        mvc.perform(head(media)).andExpect(status().isUnauthorized());
        mvc.perform(get(media).header("Authorization", bearer()).header("Range", "bytes=0-1"))
                .andExpect(status().isNotFound()).andExpect(content().string(""));
        mvc.perform(head(media).header("Authorization", bearer()))
                .andExpect(status().isNotFound());
        for (String unknown : List.of(media.replace(QUESTION.toString(), UUID.randomUUID().toString()),
                BASE + "/" + UUID.randomUUID() + "/questions/" + QUESTION + "/media/audio",
                media.replace("/media/audio", "/media/video"))) {
            mvc.perform(get(unknown).header("Authorization", owner))
                    .andExpect(status().isNotFound()).andExpect(content().string(""));
        }
        assertThat(CALLS).isEmpty();
    }

    @Test
    void invalidOrAbsentSnapshotReferencesAreHiddenAndNeverReachContent() throws Exception {
        String media = startAudio();
        UUID attempt = UUID.fromString(media.split("/")[4]);
        for (String bad : List.of("", "https://outside.invalid/a.mp3", "//outside.invalid/a.mp3",
                "file:///a.mp3", "/legacy/a.mp3", "/ms/v1/contents/media/../a.mp3",
                "/ms/v1/contents/media/%2e%2e", "/ms/v1/contents/media/a.mp3?token=foo")) {
            storeAudio(attempt, bad);
            mvc.perform(get(media).header("Authorization", owner)).andExpect(status().isNotFound());
            assertThat(getAttempt(attempt).at("/questions/0/audioUrl").isNull()).isTrue();
        }
        storeAudio(attempt, null);
        mvc.perform(get(media).header("Authorization", owner)).andExpect(status().isNotFound());
        assertThat(getAttempt(attempt).at("/questions/0/audioUrl").isNull()).isTrue();
        assertThat(CALLS).isEmpty();
    }

    @Test
    void upstreamErrorsIncludingRegistryDenialsAndRedirectNeverFallBack() throws Exception {
        String media = startAudio();
        for (int code : List.of(404, 410, 500, 302)) {
            upstreamStatus = code;
            mvc.perform(get(media).header("Authorization", owner))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Cache-Control", PRIVATE))
                    .andExpect(content().string("{\"code\":\"MEDIA_UNAVAILABLE\"}"));
        }
        mvc.perform(head(media).header("Authorization", owner))
                .andExpect(status().isServiceUnavailable()).andExpect(content().string(""));
        assertThat(CALLS).hasSize(5).allMatch(call -> call.path().equals(M4 + "listening.mp3"));
    }

    @Test
    void timeoutReturnsMediaUnavailableWithoutFallback() throws Exception {
        String media = startAudio();
        upstreamStatus = 0;
        mvc.perform(get(media).header("Authorization", owner))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string("{\"code\":\"MEDIA_UNAVAILABLE\"}"));
        assertThat(CALLS).extracting(Call::path).containsExactly(M4 + "listening.mp3");
    }

    @Test
    void premiumAttemptSurvivesDowngradeAndKeepsSnapshotAndOutbox() throws Exception {
        premium = true;
        plan = "PRO";
        String media = startAudio();
        UUID attempt = UUID.fromString(media.split("/")[4]);
        plan = "FREE";

        mvc.perform(get(media).header("Authorization", owner)).andExpect(status().isOk());
        var answered = parse(mvc.perform(put(BASE + "/{attempt}/answers/{question}", attempt, QUESTION)
                        .header("Authorization", owner).contentType("application/json").content("{\"choice\":\"A\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertMedia(answered, attempt);

        var graded = parse(mvc.perform(post(BASE + "/{attempt}/submit", attempt).header("Authorization", owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(graded.path("status").asText()).isEqualTo("GRADED");
        assertThat(graded.path("correct").asInt()).isEqualTo(1);
        assertMedia(graded, attempt);
        assertMedia(getAttempt(attempt), attempt);
        var listed = parse(mvc.perform(get(BASE).header("Authorization", owner)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertMedia(listed.get(0), attempt);
        mvc.perform(get(media.replace("/audio", "/image")).header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "image/png"));

        assertThat(CALLS).extracting(Call::path).containsExactly(M4 + "listening.mp3", M4 + "photo.png");
        assertThat(jdbc.queryForMap("select audio_url, image_url from attempt_questions where attempt_id = ?", attempt))
                .containsEntry("audio_url", STORED_AUDIO).containsEntry("image_url", STORED_IMAGE);
        assertThat(jdbc.queryForObject("select count(*) from event_outbox where aggregate_id = ?", Integer.class, attempt))
                .isEqualTo(1);
        mvc.perform(post(BASE).header("Authorization", owner).contentType("application/json").content(startPayload()))
                .andExpect(status().isForbidden());
    }

    @Test
    void structuredStartValidatesPayloadAndRequiresThePlan() throws Exception {
        UUID key = UUID.randomUUID();
        for (String duration : List.of("0", "4", "7", "125", "5.0", "\"5\"")) {
            mvc.perform(examStart(key, examPayload("[2]", duration))).andExpect(status().isBadRequest());
        }
        for (String parts : List.of("[]", "[2,2]", "[0]", "[8]", "[2.0]", "[null]")) {
            mvc.perform(examStart(key, examPayload(parts, "5"))).andExpect(status().isBadRequest());
        }
        String both = examPayload("[2]", "5").replace("{", "{\"quizId\":\"" + QUIZ + "\",");
        mvc.perform(examStart(key, both)).andExpect(status().isBadRequest());
        mvc.perform(post(BASE).header("Authorization", owner).contentType("application/json")
                .content(examPayload("[2]", "5"))).andExpect(status().isBadRequest());
        assertThat(CALLS).isEmpty();

        premium = true;
        mvc.perform(examStart(key, examPayload("[2]", "5"))).andExpect(status().isForbidden());
        plan = "PRO";
        mvc.perform(examStart(key, examPayload("[2]", "5"))).andExpect(status().isCreated());
    }

    @Test
    void structuredSnapshotProgressMediaAndConcurrentGrade() throws Exception {
        UUID key = UUID.randomUUID();
        String payload = examPayload("[7,2]", "5");
        var created = parse(mvc.perform(examStart(key, payload)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        UUID id = UUID.fromString(created.path("id").asText());
        assertThat(created.at("/parts/0").asInt()).isEqualTo(2);
        assertThat(created.at("/sections/1/firstPosition").asInt()).isEqualTo(2);
        assertThat(created.at("/questions/0/position").asInt()).isEqualTo(1);
        assertThat(created.at("/questions/0/examPosition").asInt()).isEqualTo(7);
        assertThat(created.at("/questions/0/choices/D").isMissingNode()).isTrue();
        assertThat(created.at("/questions/0/correctChoice").isNull()).isTrue();
        var resumed = getAttempt(id);
        assertThat(resumed.path("sections")).isEqualTo(created.path("sections"));
        assertThat(resumed.path("questions")).isEqualTo(created.path("questions"));
        assertThat(jdbc.queryForObject("select revision_id from attempts where attempt_id = ?", UUID.class, id))
                .isEqualTo(REVISION);

        mvc.perform(examStart(key, examPayload("[2,7]", "5"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()));
        mvc.perform(examStart(key, examPayload("[2]", "5"))).andExpect(status().isConflict());
        assertThat(usage(id)).isEqualTo(1);
        mvc.perform(get(BASE).header("Authorization", owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].totalQuestions").value(2))
                .andExpect(jsonPath("$[0].questions").doesNotExist());
        mvc.perform(get(BASE + "/" + id).header("Authorization", bearer())).andExpect(status().isNotFound());

        String media = BASE + "/" + id + "/groups/" + GROUP + "/media/" + MEDIA;
        mvc.perform(get(media).header("Authorization", bearer())).andExpect(status().isNotFound());
        mvc.perform(get(media.replace(GROUP.toString(), UUID.randomUUID().toString()))
                .header("Authorization", owner)).andExpect(status().isNotFound());
        mvc.perform(get(media).header("Authorization", owner).header("Range", "bytes=1-2"))
                .andExpect(status().isPartialContent()).andExpect(header().string("Cache-Control", PRIVATE));
        assertThat(CALLS).contains(new Call(EXAM_ROOT + "exam-media/" + MEDIA, "GET", "bytes=1-2", null, KEY));

        String attempt = BASE + "/" + id;
        String answer = attempt + "/answers/" + QUESTION;
        mvc.perform(put(answer).header("Authorization", owner).contentType("application/json")
                .content("{\"choice\":\"D\"}")).andExpect(status().isBadRequest());
        mvc.perform(put(answer).header("Authorization", owner).contentType("application/json")
                .content("{\"choice\":\"A\"}")).andExpect(status().isOk());
        jdbc.update("update attempts set created_at = now() - interval '10 minutes' where attempt_id = ?", id);
        mvc.perform(put(attempt + "/progress").header("Authorization", owner).contentType("application/json")
                .content("{\"currentPosition\":2,\"elapsedSeconds\":303,\"clientRevision\":1}"))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(put(attempt + "/progress").header("Authorization", owner).contentType("application/json")
                .content("{\"currentPosition\":2,\"elapsedSeconds\":300,\"clientRevision\":1}"))
                .andExpect(status().isOk());

        try (var pool = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var first = pool.submit(() -> timedSubmit(attempt, ready));
            var second = pool.submit(() -> timedSubmit(attempt, ready));
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(second.get(10, TimeUnit.SECONDS));
        }
        var grade = timedSubmit(attempt, new CountDownLatch(1));
        assertThat(grade.path("finishReason").asText()).isEqualTo("TIME_LIMIT");
        assertThat(grade.at("/breakdown/0/answered").asInt()).isEqualTo(1);
        assertThat(grade.at("/breakdown/0/correct").asInt()).isEqualTo(1);
        assertThat(grade.at("/listening/correct").asInt()).isEqualTo(1);
        assertThat(grade.at("/reading/total").asInt()).isEqualTo(1);
        assertThat(grade.at("/reading/correct").asInt()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from event_outbox where aggregate_id = ?", Integer.class, id))
                .isEqualTo(1);
    }

    @Test
    void simultaneousStartsWithTheSameKeyReserveQuotaOnce() throws Exception {
        UUID key = UUID.randomUUID();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var first = pool.submit(() -> concurrentStart(key, ready));
            var second = pool.submit(() -> concurrentStart(key, ready));
            var a = first.get(10, TimeUnit.SECONDS);
            var b = second.get(10, TimeUnit.SECONDS);
            assertThat(List.of(a.getStatus(), b.getStatus())).containsExactlyInAnyOrder(200, 201);
            UUID id = UUID.fromString(parse(a.getContentAsString()).path("id").asText());
            assertThat(parse(b.getContentAsString()).path("id").asText()).isEqualTo(id.toString());
            assertThat(usage(id)).isEqualTo(1);
        }
    }

    private org.springframework.mock.web.MockHttpServletResponse concurrentStart(UUID key, CountDownLatch ready)
            throws Exception {
        ready.countDown();
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        return mvc.perform(examStart(key, examPayload("[2]", "5"))).andReturn().getResponse();
    }

    @Test
    void missingSectionRollsBackQuotaAndEarlyTimeLimitIsManual() throws Exception {
        UUID key = UUID.randomUUID();
        incompleteExam = true;
        mvc.perform(examStart(key, examPayload("[7]", "5"))).andExpect(status().isServiceUnavailable());
        incompleteExam = false;
        var created = parse(mvc.perform(examStart(key, examPayload("[7]", "5"))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        UUID id = UUID.fromString(created.path("id").asText());
        assertThat(usage(id)).isEqualTo(1);
        assertThat(timedSubmit(BASE + "/" + id, new CountDownLatch(1)).path("finishReason").asText())
                .isEqualTo("MANUAL");
    }

    private Integer usage(UUID id) {
        return jdbc.queryForObject("""
                select q.used_count from daily_attempt_usage q
                join attempts a on a.user_id = q.user_id where a.attempt_id = ?
                """, Integer.class, id);
    }

    private JsonNode timedSubmit(String attempt, CountDownLatch ready) throws Exception {
        ready.countDown();
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        return parse(mvc.perform(post(attempt + "/submit").header("Authorization", owner)
                        .contentType("application/json").content("{\"reason\":\"TIME_LIMIT\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder examStart(UUID key, String payload) {
        return post(BASE).header("Authorization", owner).header("Idempotency-Key", key.toString())
                .contentType("application/json").content(payload);
    }

    private static String examPayload(String parts, String duration) {
        return """
                {"testId":"%s","parts":%s,"durationMinutes":%s}
                """.formatted(EXAM, parts, duration);
    }

    private String startAudio() throws Exception {
        JsonNode started = parse(mvc.perform(post(BASE).header("Authorization", owner).contentType("application/json")
                        .content(startPayload())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertMedia(started, UUID.fromString(started.path("id").asText()));
        CALLS.clear();
        return started.at("/questions/0/audioUrl").asText();
    }

    private static void assertMedia(JsonNode view, UUID attempt) {
        String prefix = BASE + "/" + attempt + "/questions/" + QUESTION + "/media/";
        assertThat(view.at("/questions/0/audioUrl").asText()).isEqualTo(prefix + "audio");
        assertThat(view.at("/questions/0/imageUrl").asText()).isEqualTo(prefix + "image");
        assertThat(view.at("/questions/0/mediaAccess").asText()).isEqualTo("AUTH");
    }

    private void storeAudio(UUID attempt, String reference) {
        jdbc.update("update attempt_questions set audio_url = ? where attempt_id = ?", reference, attempt);
    }

    private JsonNode getAttempt(UUID attempt) throws Exception {
        return parse(mvc.perform(get(BASE + "/{attempt}", attempt).header("Authorization", owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private String bearer() {
        return "Bearer " + tokens.issue(UUID.randomUUID(), "LEARNER");
    }

    private static String startPayload() {
        return "{\"quizId\":\"" + QUIZ + "\"}";
    }

    private static JsonNode parse(String body) {
        return JSON.readTree(body);
    }

    private static String stubUrl() {
        return "http://127.0.0.1:" + STUB.getAddress().getPort();
    }

    private static HttpServer startStub() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", AttemptMediaDatabaseIT::respond);
            server.start();
            return server;
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot start test HTTP stub", failure);
        }
    }

    private static void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            var request = exchange.getRequestHeaders();
            String path = exchange.getRequestURI().getPath();
            String range = request.getFirst("Range");
            String method = exchange.getRequestMethod();
            CALLS.add(new Call(path, method, range, request.getFirst("If-Range"), request.getFirst("X-Service-Key")));
            if (!KEY.equals(request.getFirst("X-Service-Key"))) {
                exchange.sendResponseHeaders(403, -1);
            } else if (path.equals(EXAM_ROOT + "exam-sets/" + EXAM + "/snapshot")) {
                send(exchange, 200, examSnapshot());
            } else if (path.endsWith("/snapshot")) {
                var question = Map.of("id", QUESTION, "prompt", "Prompt", "choices", Map.of("A", "A", "B", "B", "C", "C", "D", "D"),
                        "correctChoice", "A", "explanation", "Explanation", "audioUrl", STORED_AUDIO, "imageUrl", STORED_IMAGE);
                send(exchange, 200, JSON.writeValueAsString(Map.of("quiz", Map.of("premium", premium),
                        "questions", List.of(question))));
            } else if (path.startsWith("/api/v1/memberships/internal/")) {
                send(exchange, 200, JSON.writeValueAsString(Map.of("planCode", plan, "maxPracticePerDay", 10)));
            } else if (!path.startsWith(M4) && !path.equals(EXAM_ROOT + "exam-media/" + MEDIA)) {
                exchange.sendResponseHeaders(404, -1);
            } else if (upstreamStatus == 0) {
                // Send headers, then leave the body unreadable until the client's read timeout fires.
                exchange.sendResponseHeaders(200, 4);
                try {
                    Thread.sleep(3_500);
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                }
            } else if (upstreamStatus != 200) {
                exchange.getResponseHeaders().set("Location", "/ms/v1/contents/media/listening.mp3");
                send(exchange, upstreamStatus, KEY);
            } else {
                var headers = exchange.getResponseHeaders();
                headers.set("Content-Type", path.endsWith(".png") ? "image/png" : "audio/mpeg");
                headers.set("Accept-Ranges", "bytes");
                headers.set("ETag", "\"fixture\"");
                headers.set("Cache-Control", "public");
                if ("bytes=9-".equals(range)) {
                    headers.set("Content-Range", "bytes */4");
                    exchange.sendResponseHeaders(416, -1);
                } else if ("bytes=1-2".equals(range)) {
                    headers.set("Content-Range", "bytes 1-2/4");
                    send(exchange, 206, "bc");
                } else {
                    send(exchange, 200, "abcd");
                }
            }
        }
    }

    private static String examSnapshot() {
        var listening = Map.of("part", 2, "groups", List.of(Map.of("id", GROUP, "position", 1, "kind", "item",
                "documents", List.of(Map.of("id", UUID.randomUUID(), "position", 1, "kind", "audio",
                        "media", Map.of("mediaId", MEDIA, "contentType", "audio/mpeg"))),
                "questions", List.of(Map.of("id", QUESTION, "examPosition", 7, "prompt", "Listen",
                        "choices", Map.of("A", "A", "B", "B", "C", "C"), "correct", "A", "explanation", "Listen again")))));
        var reading = Map.of("part", 7, "groups", List.of(Map.of("id", UUID.randomUUID(), "position", 1, "kind", "single",
                "documents", List.of(Map.of("id", UUID.randomUUID(), "position", 1, "kind", "text", "body", "Passage")),
                "questions", List.of(Map.of("id", READING, "examPosition", 147, "prompt", "Read",
                        "choices", Map.of("A", "A", "B", "B", "C", "C", "D", "D"), "correct", "D", "explanation", "Read again")))));
        String tier = premium ? "PRO" : "FREE";
        return JSON.writeValueAsString(Map.of("testId", EXAM, "revisionId", REVISION, "revision", 1,
                "title", "Example exam", "slug", "example-exam", "tier", tier, "requiredPlan", tier,
                "totalQuestions", 200, "sections", incompleteExam ? List.of(listening) : List.of(listening, reading)));
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if ("HEAD".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Content-Length", Integer.toString(bytes.length));
            exchange.sendResponseHeaders(status, -1);
        } else {
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
