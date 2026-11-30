package com.toeic.interaction.listening;

import static org.assertj.core.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import com.toeic.interaction.listening.adapters.ContentAccessClient;
import com.toeic.interaction.listening.core.ListeningException;
import com.toeic.interaction.listening.core.ListeningNote;
import com.toeic.interaction.listening.core.ListeningProgress;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class ListeningUnitTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SECRET = "super-secret-internal-key-for-unit-test-12345";

    @Test
    void clampsProgressPositionsAndRoundsPlaybackRate() {
        assertThat(ListeningProgress.clampPosition(null)).isZero();
        assertThat(ListeningProgress.clampPosition(BigDecimal.valueOf(-1))).isZero();
        assertThat(ListeningProgress.clampPosition(BigDecimal.valueOf(-999999))).isZero();
        assertThat(ListeningProgress.clampPosition(BigDecimal.ZERO)).isZero();
        assertThat(ListeningProgress.clampPosition(BigDecimal.valueOf(1234))).isEqualTo(1234);
        assertThat(ListeningProgress.clampPosition(BigDecimal.valueOf(43_200_000))).isEqualTo(43_200_000);
        assertThat(ListeningProgress.clampPosition(BigDecimal.valueOf(43_200_001))).isEqualTo(43_200_000);
        assertThat(ListeningProgress.clampPosition(new BigDecimal("999999999999999"))).isEqualTo(43_200_000);

        assertThat(ListeningProgress.clampRate(null)).isEqualByComparingTo("1.00");
        assertThat(ListeningProgress.clampRate(new BigDecimal("0.01"))).isEqualByComparingTo("0.25");
        assertThat(ListeningProgress.clampRate(new BigDecimal("0.249"))).isEqualByComparingTo("0.25");
        assertThat(ListeningProgress.clampRate(new BigDecimal("0.25"))).isEqualByComparingTo("0.25");
        assertThat(ListeningProgress.clampRate(new BigDecimal("1.234"))).isEqualByComparingTo("1.23");
        assertThat(ListeningProgress.clampRate(new BigDecimal("1.235"))).isEqualByComparingTo("1.24");
        assertThat(ListeningProgress.clampRate(new BigDecimal("4.004"))).isEqualByComparingTo("4.00");
        assertThat(ListeningProgress.clampRate(new BigDecimal("9"))).isEqualByComparingTo("4.00");
    }

    @Test
    void validatesAndTrimsNoteBodyAndPositionMs() {
        assertThat(ListeningNote.validateAndTrimBody("  hello world  ")).isEqualTo("hello world");
        String maxBody = "a".repeat(2000);
        assertThat(ListeningNote.validateAndTrimBody("  " + maxBody + "  ")).isEqualTo(maxBody);

        assertThatThrownBy(() -> ListeningNote.validateAndTrimBody(null))
                .isInstanceOfSatisfying(ListeningException.class, e -> {
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(e.code()).isEqualTo("VALIDATION_FAILED");
                });
        assertThatThrownBy(() -> ListeningNote.validateAndTrimBody("   \t\n "))
                .isInstanceOfSatisfying(ListeningException.class, e -> {
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(e.code()).isEqualTo("VALIDATION_FAILED");
                });
        assertThatThrownBy(() -> ListeningNote.validateAndTrimBody("a".repeat(2001)))
                .isInstanceOfSatisfying(ListeningException.class, e -> {
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(e.code()).isEqualTo("VALIDATION_FAILED");
                });

        assertThat(ListeningNote.validatePositionMs(null)).isNull();
        assertThat(ListeningNote.validatePositionMs(0L)).isZero();
        assertThat(ListeningNote.validatePositionMs(43_200_000L)).isEqualTo(43_200_000);
        assertThatThrownBy(() -> ListeningNote.validatePositionMs(-1L))
                .isInstanceOfSatisfying(ListeningException.class, e -> {
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(e.code()).isEqualTo("VALIDATION_FAILED");
                });
        assertThatThrownBy(() -> ListeningNote.validatePositionMs(43_200_001L))
                .isInstanceOfSatisfying(ListeningException.class, e -> {
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(e.code()).isEqualTo("VALIDATION_FAILED");
                });
    }

    @Test
    void contentAccessClientAllowsAccessibleAndRejectsInaccessibleWith404() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        AtomicReference<String> seenPath = new AtomicReference<>();
        AtomicReference<String> seenQuery = new AtomicReference<>();
        AtomicReference<String> seenKey = new AtomicReference<>();
        AtomicReference<String> responseBody = new AtomicReference<>(
                "{\"accessible\":true,\"scope\":\"PRIVATE\",\"status\":\"PUBLISHED\"}");

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            seenPath.set(exchange.getRequestURI().getPath());
            seenQuery.set(exchange.getRequestURI().getRawQuery());
            seenKey.set(exchange.getRequestHeaders().getFirst("X-Service-Key"));
            sendJson(exchange, 200, responseBody.get());
        });
        server.start();
        try {
            var client = new ContentAccessClient(
                    JSON,
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/",
                    SECRET,
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(3));

            assertThatCode(() -> client.requireAccessible(userId, lessonId)).doesNotThrowAnyException();
            assertThat(seenPath.get()).isEqualTo("/ms/v1/contents/listening/internal/lessons/" + lessonId + "/access");
            assertThat(seenQuery.get()).isEqualTo("userId=" + userId);
            assertThat(seenKey.get()).isEqualTo(SECRET);

            responseBody.set("{\"accessible\":false,\"scope\":null,\"status\":null}");
            assertThatThrownBy(() -> client.requireAccessible(userId, lessonId))
                    .isInstanceOfSatisfying(ListeningException.class, e -> {
                        assertThat(e.status()).isEqualTo(404);
                        assertThat(e.code()).isEqualTo("NOT_FOUND");
                    });
        } finally {
            server.stop(0);
        }
    }

    @Test
    void contentAccessClientFailsClosedOnHttpErrorsMalformedJsonTimeoutRedirectsAndEmptyKey(CapturedOutput output)
            throws Exception {
        UUID userId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        AtomicInteger requests = new AtomicInteger();
        AtomicInteger statusToReturn = new AtomicInteger(403);
        AtomicReference<String> bodyToReturn = new AtomicReference<>("{\"error\":\"forbidden\"}");
        AtomicInteger redirectTargetRequests = new AtomicInteger();

        HttpServer redirectTarget = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        redirectTarget.createContext("/", exchange -> {
            redirectTargetRequests.incrementAndGet();
            sendJson(exchange, 200, "{\"accessible\":true}");
        });
        redirectTarget.start();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            int n = requests.incrementAndGet();
            if (statusToReturn.get() == 302) {
                exchange.getResponseHeaders().add("Location",
                        "http://127.0.0.1:" + redirectTarget.getAddress().getPort() + "/ok");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
                return;
            }
            if (statusToReturn.get() == 2099) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                sendJson(exchange, 200, "{\"accessible\":true}");
                return;
            }
            sendJson(exchange, statusToReturn.get(), bodyToReturn.get());
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        try {
            var emptyKeyClient = new ContentAccessClient(JSON, baseUrl, "   ",
                    Duration.ofMillis(500), Duration.ofMillis(500));
            assertDependencyUnavailable(() -> emptyKeyClient.requireAccessible(userId, lessonId));
            assertThat(requests.get()).isZero();

            var client = new ContentAccessClient(JSON, baseUrl, SECRET,
                    Duration.ofSeconds(2), Duration.ofSeconds(3));

            statusToReturn.set(403);
            assertDependencyUnavailable(() -> client.requireAccessible(userId, lessonId));

            statusToReturn.set(500);
            assertDependencyUnavailable(() -> client.requireAccessible(userId, lessonId));

            statusToReturn.set(302);
            assertDependencyUnavailable(() -> client.requireAccessible(userId, lessonId));
            assertThat(redirectTargetRequests.get()).isZero();

            statusToReturn.set(200);
            for (String malformed : new String[]{"not-json", "{}", "{\"accessible\":\"true\"}", "{\"accessible\":null}", "[]"}) {
                bodyToReturn.set(malformed);
                assertDependencyUnavailable(() -> client.requireAccessible(userId, lessonId));
            }

            var timeoutClient = new ContentAccessClient(JSON, baseUrl, SECRET,
                    Duration.ofSeconds(1), Duration.ofMillis(150));
            statusToReturn.set(2099);
            assertDependencyUnavailable(() -> timeoutClient.requireAccessible(userId, lessonId));
        } finally {
            server.stop(0);
            redirectTarget.stop(0);
        }

        assertThat(output.getAll()).doesNotContain(SECRET);
    }

    private static void assertDependencyUnavailable(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(ListeningException.class, e -> {
                    assertThat(e.status()).isEqualTo(503);
                    assertThat(e.code()).isEqualTo("DEPENDENCY_UNAVAILABLE");
                    assertThat(e.getMessage()).doesNotContain(SECRET);
                });
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
