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
            } else if (path.endsWith("/snapshot")) {
                var question = Map.of("id", QUESTION, "prompt", "Prompt", "choices", Map.of("A", "A", "B", "B", "C", "C", "D", "D"),
                        "correctChoice", "A", "explanation", "Explanation", "audioUrl", STORED_AUDIO, "imageUrl", STORED_IMAGE);
                send(exchange, 200, JSON.writeValueAsString(Map.of("quiz", Map.of("premium", premium),
                        "questions", List.of(question))));
            } else if (path.startsWith("/api/v1/memberships/internal/")) {
                send(exchange, 200, JSON.writeValueAsString(Map.of("planCode", plan, "maxPracticePerDay", 10)));
            } else if (!path.startsWith(M4)) {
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
