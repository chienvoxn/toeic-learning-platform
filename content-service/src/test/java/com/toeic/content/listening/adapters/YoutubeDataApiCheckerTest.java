package com.toeic.content.listening.adapters;

import static com.toeic.content.listening.core.YoutubeVideoStatusChecker.Reason.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker.Reason;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class YoutubeDataApiCheckerTest {
    private static final String ID = "aBcD_123-Xy";
    private static final String ALLOWED = status(false, true, "public", "processed");
    private final String key = UUID.randomUUID().toString();
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger redirected = new AtomicInteger();
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.EPOCH);
    private final AtomicReference<Reply> reply = new AtomicReference<>(new Reply(200, ALLOWED, false));
    private HttpServer server;
    private ExecutorService executor;
    private URI endpoint;

    private record Reply(int status, String body, boolean stall) {}

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        server.createContext("/videos", this::handle);
        server.createContext("/redirected", exchange -> {
            redirected.incrementAndGet();
            exchange.close();
        });
        server.start();
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/videos");
    }

    @AfterEach
    void stop() {
        server.stop(0);
        executor.shutdownNow();
    }

    @ParameterizedTest
    @CsvSource({"false,true,public,processed,ALLOW", "false,true,unlisted,processed,ALLOW",
            "true,true,public,processed,MADE_FOR_KIDS", "false,false,public,processed,NOT_EMBEDDABLE",
            "false,true,private,processed,UNAVAILABLE", "false,true,public,uploaded,UNAVAILABLE"})
    void requiresEveryStatusToAllowEmbedding(boolean kids, boolean embed, String privacy, String upload,
                                             String expected) {
        reply.set(new Reply(200, status(kids, embed, privacy, upload), false));
        var result = checker().check(ID);
        assertThat(result.embed()).isEqualTo("ALLOW".equals(expected));
        assertThat(result.reason()).isEqualTo(result.embed() ? null : Reason.valueOf(expected));
        assertThat(calls).hasValue(1);
    }

    @Test
    void missingItemsAreUnavailableAndIncompleteStatusFailsClosed() {
        var checker = checker();
        reply.set(new Reply(200, "{\"items\":[]}", false));
        assertThat(checker.check(ID).reason()).isEqualTo(UNAVAILABLE);
        reply.set(new Reply(200, "{\"items\":[{\"id\":\"%s\",\"status\":{\"embeddable\":true}}]}", false));
        assertThat(checker.check("abcdefghijk").reason()).isEqualTo(STATUS_UNKNOWN);
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 403, 500})
    void rejectsHttpErrorsWithoutFollowingRedirectsOrLoggingKey(int status, CapturedOutput output) {
        reply.set(new Reply(status, "{\"error\":\"key=" + key + "\"}", false));
        var result = checker().check(ID);
        assertThat(result.embed()).isFalse();
        assertThat(result.reason()).isEqualTo(STATUS_UNKNOWN);
        assertThat(redirected).hasValue(0);
        assertThat(calls).hasValue(1);
        assertThat(result.toString()).doesNotContain(key);
        assertThat(output.getAll()).doesNotContain(key, "key=");
    }

    @Test
    void rejectsInvalidJsonAndOversizedBody() {
        var checker = checker();
        reply.set(new Reply(200, "{bad", false));
        assertThat(checker.check(ID).reason()).isEqualTo(STATUS_UNKNOWN);
        reply.set(new Reply(200, String.format(ALLOWED, ID) + " ".repeat(65_536), false));
        assertThat(checker.check("abcdefghijk").reason()).isEqualTo(STATUS_UNKNOWN);
    }

    @Test
    void timesOutWhileReadingTheBodyAndDiscardsHttpException(CapturedOutput output) {
        reply.set(new Reply(200, ALLOWED, true));
        var result = new YoutubeDataApiChecker(endpoint, key, JsonMapper.builder().build(), clock(),
                Duration.ofMillis(750)).check(ID);
        assertThat(result.reason()).isEqualTo(STATUS_UNKNOWN);
        assertThat(calls).hasValue(1);
        assertThat(output.getAll()).doesNotContain(key);
    }

    @Test
    void rejectsInvalidIdAndMissingKeyWithoutSendingHttpRequests() {
        assertThat(checker().check("invalid&key=other").reason()).isEqualTo(STATUS_UNKNOWN);
        assertThat(new YoutubeDataApiChecker(endpoint, "", JsonMapper.builder().build(), clock()).check(ID).reason())
                .isEqualTo(STATUS_UNKNOWN);
        assertThat(calls).hasValue(0);
    }

    @Test
    void expiresKnownAtOneHourAndUnknownAtThirtySeconds() {
        var checker = checker();
        assertThat(checker.check(ID).embed()).isTrue();
        now.set(Instant.EPOCH.plusSeconds(3599));
        assertThat(checker.check(ID).embed()).isTrue();
        assertThat(calls).hasValue(1);
        now.set(Instant.EPOCH.plusSeconds(3600));
        reply.set(new Reply(500, "unavailable", false));
        assertThat(checker.check(ID).reason()).isEqualTo(STATUS_UNKNOWN);
        now.set(Instant.EPOCH.plusSeconds(3629));
        assertThat(checker.check(ID).reason()).isEqualTo(STATUS_UNKNOWN);
        assertThat(calls).hasValue(2);
        now.set(Instant.EPOCH.plusSeconds(3630));
        reply.set(new Reply(200, ALLOWED, false));
        assertThat(checker.check(ID).embed()).isTrue();
        assertThat(calls).hasValue(3);
    }

    @Test
    void evictsLeastRecentlyUsedEntryAfterOneThousand() {
        var checker = checker();
        for (int index = 0; index < 1_000; index++) {
            assertThat(checker.check(videoId(index)).embed()).isTrue();
        }
        assertThat(checker.check(videoId(0)).embed()).isTrue();
        assertThat(checker.check(videoId(1_000)).embed()).isTrue();
        assertThat(calls).hasValue(1_001);
        assertThat(checker.check(videoId(0)).embed()).isTrue();
        assertThat(calls).hasValue(1_001);
        assertThat(checker.check(videoId(1)).embed()).isTrue();
        assertThat(calls).hasValue(1_002);
    }

    private static String videoId(int index) {
        return String.format(Locale.ROOT, "fixture%04d", index);
    }

    private static String status(boolean kids, boolean embed, String privacy, String upload) {
        return """
                {"items":[{"id":"%%s","status":{"madeForKids":%b,"embeddable":%b,"privacyStatus":"%s",
                "uploadStatus":"%s"}}]}
                """.formatted(kids, embed, privacy, upload);
    }

    private YoutubeDataApiChecker checker() {
        return new YoutubeDataApiChecker(endpoint, key, JsonMapper.builder().build(), clock());
    }

    private Clock clock() {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            calls.incrementAndGet();
            String query = exchange.getRequestURI().getRawQuery();
            String prefix = "part=id,status&id=";
            String suffix = "&key=" + key;
            if (query == null || !query.startsWith(prefix) || !query.endsWith(suffix)) {
                exchange.sendResponseHeaders(400, -1);
                return;
            }
            String id = query.substring(prefix.length(), query.length() - suffix.length());
            Reply fixture = reply.get();
            if (fixture.status() == 302) {
                exchange.getResponseHeaders().set("Location", "/redirected");
            }
            exchange.getResponseHeaders().set("Connection", "close");
            String body = fixture.body().contains("%s") ? fixture.body().formatted(id) : fixture.body();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(fixture.status(), bytes.length);
            if (fixture.stall()) {
                try {
                    Thread.sleep(Duration.ofSeconds(5));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            exchange.getResponseBody().write(bytes);
        }
    }
}
