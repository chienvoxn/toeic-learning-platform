package com.toeic.vocabulary.entrypoints;

import static org.junit.jupiter.api.Assertions.*;

import com.toeic.vocabulary.adapters.security.TokenService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@EnabledIfEnvironmentVariable(named = "TOEIC_VOCAB_TEST_DB_URL", matches = "jdbc:postgresql:.*")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "auth.jwt-secret=phase3b-fixture-key-for-isolated-vocabulary-tests",
        "services.internal-key=phase3b-fixture-internal-key",
        "toeic.vocabulary.outbox.enabled=false"
})
class VocabularyDatabaseIntegrationTest {

    @LocalServerPort private int port;
    @Autowired private TokenService tokens;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();
    private static String testSchema;

    private static final UUID CARD_1 = UUID.fromString("c1111111-1111-4111-8111-111111111001");
    private static final UUID CARD_2 = UUID.fromString("c1111111-1111-4111-8111-111111111002");

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry properties) {
        String url = System.getenv("TOEIC_VOCAB_TEST_DB_URL");
        String user = System.getenv().getOrDefault("TOEIC_VOCAB_TEST_DB_USER", "toeic");
        String password = System.getenv().getOrDefault("TOEIC_VOCAB_TEST_DB_PASSWORD", "toeic_password");
        String schema = "vocab_test_" + UUID.randomUUID().toString().replace("-", "");
        testSchema = schema;

        Flyway.configure()
                .dataSource(url, user, password)
                .schemas(schema)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        String urlWithSchema = url.contains("?")
                ? url + "&currentSchema=" + schema
                : url + "?currentSchema=" + schema;
        properties.add("spring.datasource.url", () -> urlWithSchema);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> password);
        properties.add("spring.flyway.schemas", () -> schema);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> schema);
    }

    private HttpResponse<String> sendPost(String token, String jsonBody) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/ms/v1/vocabulary/reviews"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    // Captured against 0cb6a89f with the same request sequence and V5 seed database.
    @Test
    void seedEndpointsMatchBaselineSnapshot() throws Exception {
        String token = tokens.issue(UUID.randomUUID(), "LEARNER");
        ObjectNode snapshot = json.createObjectNode();
        JsonNode lookup = snapshotGet(token, "/lookup?word=obligated");
        String deckId = lookup.get("deckId").asText();

        snapshot.set("decks", snapshotGet(token, "/decks"));
        snapshot.set("detail", snapshotGet(token, "/decks/" + deckId));
        snapshot.set("queue", snapshotGet(token, "/reviews/queue?deckId=" + deckId + "&limit=2"));
        var reviewed = sendPost(token, """
                {"requestId":"eeeeeeee-1111-4111-8111-111111111001","cardId":"%s",
                 "rating":"GOOD","expectedVersion":0}
                """.formatted(lookup.get("cardId").asText()));
        assertEquals(200, reviewed.statusCode(), reviewed.body());
        snapshot.set("review", json.readTree(reviewed.body()));
        snapshot.set("progress", snapshotGet(token, "/progress/me"));
        snapshot.set("history", snapshotGet(token, "/reviews/history?deckId=" + deckId));
        snapshot.set("lookup", lookup);

        HttpRequest save = snapshotRequest(token, "/saved-cards").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"cardId":"%s"}
                        """.formatted(lookup.get("cardId").asText())))
                .build();
        var saved = http.send(save, HttpResponse.BodyHandlers.ofString());
        assertEquals(201, saved.statusCode(), saved.body());
        snapshot.set("savedCard", json.readTree(saved.body()));
        snapshot.set("lookupAfterSave", snapshotGet(token, "/lookup?word=obligated"));
        normalizeSnapshot(snapshot);
        try (var resource = getClass().getResourceAsStream("/seed-endpoints-v5.json")) {
            assertNotNull(resource);
            assertEquals(json.readTree(resource), snapshot);
        }
    }

    private JsonNode snapshotGet(String token, String path) throws Exception {
        var response = http.send(snapshotRequest(token, path).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private HttpRequest.Builder snapshotRequest(String token, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ms/v1/vocabulary" + path))
                .header("Authorization", "Bearer " + token).timeout(Duration.ofSeconds(10));
    }

    private static void normalizeSnapshot(JsonNode node) {
        if (node instanceof ObjectNode object) {
            if (object.has("isSystemGenerated")) {
                object.remove(List.of("ownerType", "isMine", "visibility", "status", "version", "license",
                        "authorAttribution", "copiedFromDeckId", "removedReasonCode"));
            }
            for (String field : List.of("generatedAt", "asOfUtc", "dueAt", "reviewedAt", "reviewId", "savedDeckId")) {
                if (object.hasNonNull(field)) object.put(field, "<generated>");
            }
        }
        node.forEach(VocabularyDatabaseIntegrationTest::normalizeSnapshot);
    }

    @Test
    @DisplayName("Flyway V1+V2 Seed Integrity: 5 published decks and 100 cards exist")
    void testFlywaySeedIntegrity() {
        Integer deckCount = jdbc.queryForObject("SELECT count(*) FROM " + testSchema + ".decks WHERE published = true", Integer.class);
        assertEquals(5, deckCount, "Must have exactly 5 published decks seeded");

        Integer cardCount = jdbc.queryForObject("SELECT count(*) FROM " + testSchema + ".flashcards", Integer.class);
        assertEquals(100, cardCount, "Must have exactly 100 flashcards seeded");
    }

    @Test
    @DisplayName("Concurrency Case 1: 2 threads, same learner, same card, expectedVersion=0, different requestIds. Exactly one 200, one STALE_VERSION 409")
    void concurrencyCase1_RaceOnFirstReview() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID req1 = UUID.randomUUID();
        UUID req2 = UUID.randomUUID();

        String body1 = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"GOOD\",\"expectedVersion\":0}", req1, CARD_1);
        String body2 = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"HARD\",\"expectedVersion\":0}", req2, CARD_1);

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        Callable<HttpResponse<String>> task1 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return sendPost(token, body1);
        };
        Callable<HttpResponse<String>> task2 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return sendPost(token, body2);
        };

        Future<HttpResponse<String>> f1 = pool.submit(task1);
        Future<HttpResponse<String>> f2 = pool.submit(task2);

        HttpResponse<String> r1 = f1.get(10, TimeUnit.SECONDS);
        HttpResponse<String> r2 = f2.get(10, TimeUnit.SECONDS);
        pool.shutdown();

        List<Integer> statuses = List.of(r1.statusCode(), r2.statusCode());
        assertTrue(statuses.contains(200), "Exactly one request must succeed with 200 OK");
        assertTrue(statuses.contains(409), "The other request must fail with 409 Conflict");

        HttpResponse<String> conflictResp = (r1.statusCode() == 409) ? r1 : r2;
        JsonNode err = json.readTree(conflictResp.body());
        assertEquals("STALE_VERSION", err.path("code").asText());

        Integer finalVersion = jdbc.queryForObject(
                "SELECT version FROM " + testSchema + ".learner_card_progress WHERE learner_id = ? AND card_id = ?",
                Integer.class, learner, CARD_1
        );
        assertEquals(1, finalVersion, "Final progress version must be exactly 1");

        Integer logCount = jdbc.queryForObject(
                "SELECT count(*) FROM " + testSchema + ".review_logs WHERE learner_id = ? AND card_id = ?",
                Integer.class, learner, CARD_1
        );
        assertEquals(1, logCount, "Exactly 1 review log must be inserted");
    }

    @Test
    @DisplayName("Concurrency Case 2: 2 concurrent requests with identical requestId and payload both return 200 (one mutation, one replay)")
    void concurrencyCase2_IdenticalRequestIdReplay() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID req = UUID.randomUUID();

        String body = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"GOOD\",\"expectedVersion\":0}", req, CARD_2);

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        Callable<HttpResponse<String>> task = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return sendPost(token, body);
        };

        Future<HttpResponse<String>> f1 = pool.submit(task);
        Future<HttpResponse<String>> f2 = pool.submit(task);

        HttpResponse<String> r1 = f1.get(10, TimeUnit.SECONDS);
        HttpResponse<String> r2 = f2.get(10, TimeUnit.SECONDS);
        pool.shutdown();

        assertEquals(200, r1.statusCode(), "Both requests must return 200 OK");
        assertEquals(200, r2.statusCode(), "Both requests must return 200 OK");

        JsonNode n1 = json.readTree(r1.body());
        JsonNode n2 = json.readTree(r2.body());

        boolean replay1 = n1.path("idempotentReplay").asBoolean();
        boolean replay2 = n2.path("idempotentReplay").asBoolean();
        assertTrue((!replay1 && replay2) || (replay1 && !replay2),
                "Exactly one response must be fresh (false) and the other idempotent replay (true)");

        Integer logCount = jdbc.queryForObject(
                "SELECT count(*) FROM " + testSchema + ".review_logs WHERE learner_id = ? AND request_id = ?",
                Integer.class, learner, req
        );
        assertEquals(1, logCount, "Exactly 1 row in review_logs must exist for this requestId");
    }

    @Test
    @DisplayName("Concurrency Case 3: Concurrent same requestId, different payload: exactly one 200, one REQUEST_ID_PAYLOAD_MISMATCH 409")
    void concurrencyCase3_PayloadMismatchRejected() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID req = UUID.randomUUID();

        String bodyOriginal = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"GOOD\",\"expectedVersion\":0}", req, CARD_1);
        String bodyMismatched = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"EASY\",\"expectedVersion\":0}", req, CARD_1);

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        Callable<HttpResponse<String>> task1 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return sendPost(token, bodyOriginal);
        };
        Callable<HttpResponse<String>> task2 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return sendPost(token, bodyMismatched);
        };

        Future<HttpResponse<String>> f1 = pool.submit(task1);
        Future<HttpResponse<String>> f2 = pool.submit(task2);

        HttpResponse<String> r1 = f1.get(10, TimeUnit.SECONDS);
        HttpResponse<String> r2 = f2.get(10, TimeUnit.SECONDS);
        pool.shutdown();

        List<Integer> statuses = List.of(r1.statusCode(), r2.statusCode());
        assertTrue(statuses.contains(200), "One request must succeed with 200 OK");
        assertTrue(statuses.contains(409), "Conflicting payload on same requestId must reject with 409 Conflict");

        HttpResponse<String> conflictResp = (r1.statusCode() == 409) ? r1 : r2;
        JsonNode err = json.readTree(conflictResp.body());
        assertEquals("REQUEST_ID_PAYLOAD_MISMATCH", err.path("code").asText());
    }

    @Test
    @DisplayName("Concurrency Case 4: Different learners concurrent on identical cardId and requestId with barrier")
    void concurrencyCase4_MultiLearnerIsolation() throws Exception {
        UUID learnerA = UUID.randomUUID();
        UUID learnerB = UUID.randomUUID();
        String tokenA = tokens.issue(learnerA, "LEARNER");
        String tokenB = tokens.issue(learnerB, "LEARNER");
        UUID commonReqId = UUID.randomUUID();

        String body = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"GOOD\",\"expectedVersion\":0}", commonReqId, CARD_1);

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        Callable<HttpResponse<String>> taskA = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return sendPost(tokenA, body);
        };
        Callable<HttpResponse<String>> taskB = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return sendPost(tokenB, body);
        };

        Future<HttpResponse<String>> fA = pool.submit(taskA);
        Future<HttpResponse<String>> fB = pool.submit(taskB);

        HttpResponse<String> rA = fA.get(10, TimeUnit.SECONDS);
        HttpResponse<String> rB = fB.get(10, TimeUnit.SECONDS);
        pool.shutdown();

        assertEquals(200, rA.statusCode(), "Learner A must succeed with 200");
        assertEquals(200, rB.statusCode(), "Learner B must succeed with 200");

        Integer countA = jdbc.queryForObject(
                "SELECT count(*) FROM " + testSchema + ".learner_card_progress WHERE learner_id = ? AND card_id = ?",
                Integer.class, learnerA, CARD_1
        );
        Integer countB = jdbc.queryForObject(
                "SELECT count(*) FROM " + testSchema + ".learner_card_progress WHERE learner_id = ? AND card_id = ?",
                Integer.class, learnerB, CARD_1
        );
        assertEquals(1, countA);
        assertEquals(1, countB);
    }

    @Test
    @DisplayName("Early Review Rejection: Immediate re-review before card due returns 409 CARD_NOT_DUE")
    void testEarlyReviewRejection() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID reqInitial = UUID.randomUUID();

        // 1. First valid review (version 0 -> 1)
        String body1 = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"GOOD\",\"expectedVersion\":0}", reqInitial, CARD_1);
        HttpResponse<String> r1 = sendPost(token, body1);
        assertEquals(200, r1.statusCode());

        // 2. Immediate second review on same card (card is not due yet, due in 1 day)
        UUID reqSecond = UUID.randomUUID();
        String bodyNotDue = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"GOOD\",\"expectedVersion\":1}", reqSecond, CARD_1);
        HttpResponse<String> r2 = sendPost(token, bodyNotDue);
        assertEquals(409, r2.statusCode(), "Immediate re-review must fail with 409 CARD_NOT_DUE");

        JsonNode err = json.readTree(r2.body());
        assertEquals("CARD_NOT_DUE", err.path("code").asText());
    }

    @Test
    @DisplayName("Concurrency Case 5: Controlled review_log failure rolls back progress in disposable PostgreSQL schema")
    void concurrencyCase5_AtomicRollbackOnLogFailure() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID req = UUID.randomUUID();

        // Install a restrictive CHECK constraint or trigger on disposable test schema review_logs to force insertion failure
        // in a separate connection without affecting other tests
        String constraintName = "check_fail_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        jdbc.execute("ALTER TABLE " + testSchema + ".review_logs ADD CONSTRAINT " + constraintName + " CHECK (rating != 'AGAIN')");

        try {
            // Attempt submitting AGAIN which violates the constraint at step 12 (reviewLogStore.save)
            String body = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"AGAIN\",\"expectedVersion\":0}", req, CARD_1);
            HttpResponse<String> resp = sendPost(token, body);

            // Expect HTTP 500 INTERNAL_ERROR due to database constraint violation on log insertion
            assertEquals(500, resp.statusCode());

            // VERIFY ATOMIC ROLLBACK:
            // learner_card_progress must NOT have any row inserted or updated for this learner+card
            Integer progressCount = jdbc.queryForObject(
                    "SELECT count(*) FROM " + testSchema + ".learner_card_progress WHERE learner_id = ? AND card_id = ?",
                    Integer.class, learner, CARD_1
            );
            assertEquals(0, progressCount, "Progress must be rolled back completely upon review_log failure");

            Integer logCount = jdbc.queryForObject(
                    "SELECT count(*) FROM " + testSchema + ".review_logs WHERE learner_id = ? AND card_id = ?",
                    Integer.class, learner, CARD_1
            );
            assertEquals(0, logCount, "Review log must not be inserted");
        } finally {
            jdbc.execute("ALTER TABLE " + testSchema + ".review_logs DROP CONSTRAINT " + constraintName);
        }
    }

    @Test
    @DisplayName("Concurrency Case 6: Submit review, advance dueAt fixture, submit second review, replay first request")
    void concurrencyCase6_IdempotentReplayPreservesOriginalResult() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID req1 = UUID.randomUUID();

        // 1. Initial review on CARD_1 (version 0 -> 1)
        String body1 = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"GOOD\",\"expectedVersion\":0}", req1, CARD_1);
        HttpResponse<String> r1 = sendPost(token, body1);
        assertEquals(200, r1.statusCode());
        ObjectNode resp1 = (ObjectNode) json.readTree(r1.body());
        assertFalse(resp1.path("idempotentReplay").asBoolean());
        assertEquals(1, resp1.path("version").asInt());

        // 2. Make CARD_1 due by updating due_at in the past via direct SQL fixture
        jdbc.update("UPDATE " + testSchema + ".learner_card_progress SET due_at = now() - interval '1 hour' WHERE learner_id = ? AND card_id = ?",
                learner, CARD_1);

        // 3. Submit second review for CARD_1 (version 1 -> 2)
        UUID req2 = UUID.randomUUID();
        String body2 = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"EASY\",\"expectedVersion\":1}", req2, CARD_1);
        HttpResponse<String> r2 = sendPost(token, body2);
        assertEquals(200, r2.statusCode());
        JsonNode resp2 = json.readTree(r2.body());
        assertEquals(2, resp2.path("version").asInt());

        // 4. Replay initial req1 for CARD_1 with original payload
        HttpResponse<String> r1Replay = sendPost(token, body1);
        assertEquals(200, r1Replay.statusCode(), "Replay of original review must return 200 OK");
        ObjectNode resp1Replay = (ObjectNode) json.readTree(r1Replay.body());
        assertTrue(resp1Replay.path("idempotentReplay").asBoolean(), "idempotentReplay must be true");
        resp1.remove("idempotentReplay");
        resp1Replay.remove("idempotentReplay");
        assertEquals(resp1, resp1Replay, "Replay must preserve every field from the first persisted review");

        // Verify version in database remains 2 (no extra mutation from replay)
        Integer currentVersion = jdbc.queryForObject(
                "SELECT version FROM " + testSchema + ".learner_card_progress WHERE learner_id = ? AND card_id = ?",
                Integer.class, learner, CARD_1
        );
        assertEquals(2, currentVersion, "Progress version in database must remain 2");
    }
}
