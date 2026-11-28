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

@EnabledIfEnvironmentVariable(named = "TOEIC_VOCAB_TEST_DB_URL", matches = "jdbc:postgresql:.*")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "auth.jwt-secret=phase3b-fixture-key-for-isolated-vocabulary-tests",
        "services.internal-key=phase3b-fixture-internal-key"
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
    @DisplayName("Concurrency Case 3: Same learner/requestId with different ratings returns one 200, one REQUEST_ID_PAYLOAD_MISMATCH 409")
    void concurrencyCase3_PayloadMismatchRejected() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID req = UUID.randomUUID();

        String bodyOriginal = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"GOOD\",\"expectedVersion\":0}", req, CARD_1);
        String bodyMismatched = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"EASY\",\"expectedVersion\":0}", req, CARD_1);

        HttpResponse<String> r1 = sendPost(token, bodyOriginal);
        assertEquals(200, r1.statusCode());

        HttpResponse<String> r2 = sendPost(token, bodyMismatched);
        assertEquals(409, r2.statusCode());
        JsonNode err = json.readTree(r2.body());
        assertEquals("REQUEST_ID_PAYLOAD_MISMATCH", err.path("code").asText());
    }

    @Test
    @DisplayName("Concurrency Case 4: Different learners use identical cardId and requestId; both succeed with isolated progress")
    void concurrencyCase4_MultiLearnerIsolation() throws Exception {
        UUID learnerA = UUID.randomUUID();
        UUID learnerB = UUID.randomUUID();
        String tokenA = tokens.issue(learnerA, "LEARNER");
        String tokenB = tokens.issue(learnerB, "LEARNER");
        UUID commonReqId = UUID.randomUUID();

        String body = String.format("{\"requestId\":\"%s\",\"cardId\":\"%s\",\"rating\":\"GOOD\",\"expectedVersion\":0}", commonReqId, CARD_1);

        HttpResponse<String> rA = sendPost(tokenA, body);
        HttpResponse<String> rB = sendPost(tokenB, body);

        assertEquals(200, rA.statusCode(), "Learner A must succeed");
        assertEquals(200, rB.statusCode(), "Learner B must succeed");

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
}
