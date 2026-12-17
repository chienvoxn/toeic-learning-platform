package com.toeic.vocabulary.entrypoints;

import static org.junit.jupiter.api.Assertions.*;

import com.toeic.vocabulary.adapters.security.TokenService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "auth.jwt-secret=vocabulary-card-management-fixture-secret-only",
        "services.internal-key=vocabulary-card-fixture-internal-key",
        "toeic.vocabulary.outbox.enabled=false"
})
class VocabularyCardManagementDatabaseIT {
    private static final String DECK_METADATA = """
            {"title":"Card Ops Deck","description":"Deck for card tests","category":"OTHER","cefrLevel":"B2"}
            """;

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TokenService tokens;
    @Autowired private ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry properties) {
        String url = System.getenv("TOEIC_VOCAB_TEST_DB_URL");
        assertNotNull(url, "PostgreSQL fixture URL is required");
        String schema = "vocab_card_mgmt_" + UUID.randomUUID().toString().replace("-", "");
        properties.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema);
        properties.add("spring.datasource.username", () -> System.getenv("TOEIC_VOCAB_TEST_DB_USER"));
        properties.add("spring.datasource.password", () -> System.getenv("TOEIC_VOCAB_TEST_DB_PASSWORD"));
    }

    @Test
    void editCardPreservesProgressAndLogsAndIncrementsContentVersion() throws Exception {
        UUID teacherId = UUID.randomUUID();
        UUID learnerId = UUID.randomUUID();
        String teacherToken = token(teacherId, "TEACHER");
        String learnerToken = token(learnerId, "LEARNER");

        JsonNode deck = createDeck(teacherToken);
        UUID deckId = UUID.fromString(deck.get("deck").get("deckId").asText());
        String deckVersion = deck.get("deck").get("version").asText();

        HttpResponse<String> cardRes = send("POST", "/decks/" + deckId + "/cards", teacherToken, null, """
                {"englishWord":"  negotiate  ","ipa":"/nɪˈɡoʊʃieɪt/","partOfSpeech":"verb",
                 "vietnameseMeaning":"dam phan","exampleSentenceEn":"We negotiate terms.","exampleSentenceVi":"Chung toi dam phan."}
                """);
        assertEquals(201, cardRes.statusCode());
        String cardEtag = cardRes.headers().firstValue("ETag").orElseThrow();
        assertEquals("\"1\"", cardEtag);
        JsonNode card = json.readTree(cardRes.body());
        UUID cardId = UUID.fromString(card.get("cardId").asText());
        assertEquals("negotiate", card.get("englishWord").asText());

        // Publish deck so learner can study
        HttpResponse<String> pub = send("POST", "/decks/" + deckId + "/publish", teacherToken, deckVersion,
                """
                {"license":"OWNER_CREATED","authorAttribution":"Teacher","rightsConfirmed":true}
                """);
        assertEquals(200, pub.statusCode());

        // Learner reviews the card
        HttpResponse<String> rev = send("POST", "/reviews", learnerToken, null,
                String.format("""
                        {"cardId":"%s","rating":"GOOD","expectedVersion":0,"requestId":"%s"}
                        """, cardId, UUID.randomUUID()));
        assertEquals(200, rev.statusCode());

        int progressBefore = jdbc.queryForObject(
                "SELECT COUNT(*) FROM learner_card_progress WHERE card_id = ?", Integer.class, cardId);
        int logsBefore = jdbc.queryForObject(
                "SELECT COUNT(*) FROM review_logs WHERE card_id = ?", Integer.class, cardId);
        assertEquals(1, progressBefore);
        assertEquals(1, logsBefore);

        // Edit card on PUBLIC deck with If-Match read from GET /decks/{id}
        HttpResponse<String> deckBeforePatch = send("GET", "/decks/" + deckId, teacherToken, null, null);
        assertEquals(200, deckBeforePatch.statusCode());
        String versionFromDeckDetail = json.readTree(deckBeforePatch.body())
                .get("cards").get(0).get("contentVersion").asText();
        assertEquals("1", versionFromDeckDetail);

        HttpResponse<String> patch = send("PATCH", "/decks/" + deckId + "/cards/" + cardId, teacherToken, versionFromDeckDetail,
                """
                {"englishWord":"negotiate","vietnameseMeaning":"thuong luong"}
                """);
        assertEquals(200, patch.statusCode());
        assertEquals("\"2\"", patch.headers().firstValue("ETag").orElseThrow());
        assertEquals(2, json.readTree(patch.body()).get("contentVersion").asInt());
        JsonNode updated = json.readTree(patch.body());
        assertEquals(cardId.toString(), updated.get("cardId").asText());
        assertEquals("thuong luong", updated.get("vietnameseMeaning").asText());

        // Stale If-Match -> 409 STALE_VERSION
        HttpResponse<String> stale = send("PATCH", "/decks/" + deckId + "/cards/" + cardId, teacherToken, "1",
                """
                {"vietnameseMeaning":"stale"}
                """);
        assertEquals(409, stale.statusCode());
        assertEquals("STALE_VERSION", json.readTree(stale.body()).get("code").asText());

        // Progress and review_logs untouched
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM learner_card_progress WHERE card_id = ?", Integer.class, cardId));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM review_logs WHERE card_id = ?", Integer.class, cardId));

        // Learner sees updated content with same cardId
        HttpResponse<String> learnerView = send("GET", "/decks/" + deckId, learnerToken, null, null);
        assertEquals(200, learnerView.statusCode());
        assertEquals("thuong luong", json.readTree(learnerView.body()).get("cards").get(0).get("vietnameseMeaning").asText());
    }

    @Test
    void concurrentPatchWithSameIfMatchAllowsOnlyOneWinner() throws Exception {
        UUID teacherId = UUID.randomUUID();
        String teacherToken = token(teacherId, "TEACHER");
        UUID deckId = UUID.fromString(createDeck(teacherToken).get("deck").get("deckId").asText());
        UUID cardId = UUID.fromString(createCard(teacherToken, deckId, """
                {"englishWord":"concurrent"}
                """).get("cardId").asText());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> task = () -> {
                ready.countDown();
                assertTrue(go.await(5, TimeUnit.SECONDS));
                return send("PATCH", "/decks/" + deckId + "/cards/" + cardId, teacherToken, "1",
                        """
                        {"vietnameseMeaning":"race"}
                        """).statusCode();
            };
            var f1 = pool.submit(task);
            var f2 = pool.submit(task);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            List<Integer> codes = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            assertEquals(1, codes.stream().filter(c -> c == 200).count());
            assertEquals(1, codes.stream().filter(c -> c == 409).count());
        }
    }

    @Test
    void permissionsAndValidationEnforced() throws Exception {
        String teacherA = token(UUID.randomUUID(), "TEACHER");
        String teacherB = token(UUID.randomUUID(), "TEACHER");
        String learner = token(UUID.randomUUID(), "LEARNER");
        String admin = token(UUID.randomUUID(), "ADMIN");

        UUID deckA = UUID.fromString(createDeck(teacherA).get("deck").get("deckId").asText());
        UUID cardA = UUID.fromString(createCard(teacherA, deckA, """
                {"englishWord":"alpha"}
                """).get("cardId").asText());

        // Teacher B & Admin on Teacher A's private deck -> 404
        assertEquals(404, send("POST", "/decks/" + deckA + "/cards", teacherB, null, """
                {"englishWord":"hack"}
                """).statusCode());
        assertEquals(404, send("PATCH", "/decks/" + deckA + "/cards/" + cardA, admin, "1", """
                {"englishWord":"hack"}
                """).statusCode());

        // Learner can manage own private deck
        UUID learnerDeck = UUID.fromString(createDeck(learner).get("deck").get("deckId").asText());
        assertEquals(201, send("POST", "/decks/" + learnerDeck + "/cards", learner, null, """
                {"englishWord":"mine"}
                """).statusCode());

        // Admin can manage system deck
        HttpResponse<String> sysRes = send("POST", "/decks", admin, null, """
                {"title":"System","description":"Sys","category":"OTHER","cefrLevel":"B1","system":true}
                """);
        assertEquals(201, sysRes.statusCode());
        UUID sysDeck = UUID.fromString(json.readTree(sysRes.body()).get("deck").get("deckId").asText());
        HttpResponse<String> sysCardRes = send("POST", "/decks/" + sysDeck + "/cards", admin, null, """
                {"englishWord":"sysword"}
                """);
        assertEquals(201, sysCardRes.statusCode());
        UUID sysCardId = UUID.fromString(json.readTree(sysCardRes.body()).get("cardId").asText());

        // Admin reads contentVersion from GET /decks/{id} for system deck and PATCHes with it
        HttpResponse<String> sysDeckDetail = send("GET", "/decks/" + sysDeck, admin, null, null);
        assertEquals(200, sysDeckDetail.statusCode());
        String sysCardVersion = json.readTree(sysDeckDetail.body())
                .get("cards").get(0).get("contentVersion").asText();
        assertEquals("1", sysCardVersion);
        HttpResponse<String> sysPatch = send("PATCH", "/decks/" + sysDeck + "/cards/" + sysCardId, admin, sysCardVersion, """
                {"vietnameseMeaning":"tu he thong"}
                """);
        assertEquals(200, sysPatch.statusCode());
        assertEquals(2, json.readTree(sysPatch.body()).get("contentVersion").asInt());

        // Validation: blank, HTML, control char -> 400 VALIDATION_ERROR
        assertEquals(400, send("POST", "/decks/" + deckA + "/cards", teacherA, null, """
                {"englishWord":"   "}
                """).statusCode());
        assertEquals(400, send("POST", "/decks/" + deckA + "/cards", teacherA, null, """
                {"englishWord":"<script>alert(1)</script>"}
                """).statusCode());
        assertEquals(400, send("POST", "/decks/" + deckA + "/cards", teacherA, null, """
                {"englishWord":"bad\\u0007word"}
                """).statusCode());
        assertEquals(400, send("POST", "/decks/" + deckA + "/cards", teacherA, null, """
                {"englishWord":"overflow","position":2147483647}
                """).statusCode());
        assertEquals(400, send("PATCH", "/decks/" + deckA + "/cards/" + cardA, teacherA, "1", """
                {"position":1001}
                """).statusCode());
    }

    @Test
    void reorderAndRestoreHandlePositionsWithoutUniqueCollision() throws Exception {
        String teacher = token(UUID.randomUUID(), "TEACHER");
        UUID deckId = UUID.fromString(createDeck(teacher).get("deck").get("deckId").asText());
        UUID c1 = UUID.fromString(createCard(teacher, deckId, """
                {"englishWord":"one"}
                """).get("cardId").asText());
        UUID c2 = UUID.fromString(createCard(teacher, deckId, """
                {"englishWord":"two"}
                """).get("cardId").asText());
        UUID c3 = UUID.fromString(createCard(teacher, deckId, """
                {"englishWord":"three"}
                """).get("cardId").asText());

        // Reorder c3, c1, c2
        HttpResponse<String> orderRes = send("PUT", "/decks/" + deckId + "/cards/order", teacher, null,
                String.format("""
                        {"orderedCardIds":["%s","%s","%s"]}
                        """, c3, c1, c2));
        assertEquals(200, orderRes.statusCode());
        JsonNode ordered = json.readTree(orderRes.body());
        assertEquals(c3.toString(), ordered.get(0).get("cardId").asText());
        assertEquals(1, ordered.get(0).get("position").asInt());
        assertEquals(c2.toString(), ordered.get(2).get("cardId").asText());
        assertEquals(3, ordered.get(2).get("position").asInt());

        // Invalid order: missing, duplicate, extra -> 400
        assertEquals(400, send("PUT", "/decks/" + deckId + "/cards/order", teacher, null,
                String.format("""
                        {"orderedCardIds":["%s","%s"]}
                        """, c3, c1)).statusCode());
        assertEquals(400, send("PUT", "/decks/" + deckId + "/cards/order", teacher, null,
                String.format("""
                        {"orderedCardIds":["%s","%s","%s"]}
                        """, c3, c3, c1)).statusCode());

        // Soft-delete c3 (at position 1), create c4 at position 1, then restore c3 -> moves to max+1 (4)
        assertEquals(204, send("DELETE", "/decks/" + deckId + "/cards/" + c3, teacher, null, null).statusCode());
        assertEquals(201, send("POST", "/decks/" + deckId + "/cards", teacher, null, """
                {"englishWord":"four","position":1}
                """).statusCode());
        HttpResponse<String> restored = send("POST", "/decks/" + deckId + "/cards/" + c3 + "/restore", teacher, null, null);
        assertEquals(200, restored.statusCode());
        assertEquals(4, json.readTree(restored.body()).get("position").asInt());

        // Soft-delete c3 again and verify includeDeleted=true
        assertEquals(204, send("DELETE", "/decks/" + deckId + "/cards/" + c3, teacher, null, null).statusCode());
        HttpResponse<String> withDeleted = send("GET", "/decks/" + deckId + "?includeDeleted=true", teacher, null, null);
        assertEquals(200, withDeleted.statusCode());
        JsonNode withDeletedBody = json.readTree(withDeleted.body());
        assertEquals(4, withDeletedBody.get("cards").size());
        assertEquals(3, withDeletedBody.get("deck").get("totalCards").asInt());
        assertEquals(3, withDeletedBody.get("deck").get("newCards").asInt());
        long deletedCount = 0;
        for (JsonNode c : withDeletedBody.get("cards")) {
            if (c.hasNonNull("deletedAt")) deletedCount++;
        }
        assertEquals(1, deletedCount);
    }

    @Test
    void softDeletedCardExcludedFromQueueLookupSavedAndReviews() throws Exception {
        String teacher = token(UUID.randomUUID(), "TEACHER");
        UUID learnerId = UUID.randomUUID();
        String learner = token(learnerId, "LEARNER");

        JsonNode deck = createDeck(teacher);
        UUID deckId = UUID.fromString(deck.get("deck").get("deckId").asText());
        String deckVer = deck.get("deck").get("version").asText();
        UUID c1 = UUID.fromString(createCard(teacher, deckId, """
                {"englishWord":"ephemeralword"}
                """).get("cardId").asText());
        assertEquals(200, send("POST", "/decks/" + deckId + "/publish", teacher, deckVer, """
                {"license":"OWNER_CREATED","authorAttribution":"Teacher","rightsConfirmed":true}
                """).statusCode());

        // Save card & review it
        assertEquals(201, send("POST", "/saved-cards", learner, null,
                String.format("""
                        {"cardId":"%s"}
                        """, c1)).statusCode());
        assertEquals(200, send("POST", "/reviews", learner, null,
                String.format("""
                        {"cardId":"%s","rating":"GOOD","expectedVersion":0,"requestId":"%s"}
                        """, c1, UUID.randomUUID())).statusCode());

        // Soft-delete c1
        assertEquals(204, send("DELETE", "/decks/" + deckId + "/cards/" + c1, teacher, null, null).statusCode());

        // Lookup -> 404
        assertEquals(404, send("GET", "/lookup?word=ephemeralword", learner, null, null).statusCode());
        // POST /saved-cards -> 404
        assertEquals(404, send("POST", "/saved-cards", learner, null,
                String.format("""
                        {"cardId":"%s"}
                        """, c1)).statusCode());
        // POST /reviews -> 409 DECK_UNAVAILABLE
        HttpResponse<String> revDeleted = send("POST", "/reviews", learner, null,
                String.format("""
                        {"cardId":"%s","rating":"GOOD","expectedVersion":1,"requestId":"%s"}
                        """, c1, UUID.randomUUID()));
        assertEquals(409, revDeleted.statusCode());
        assertEquals("DECK_UNAVAILABLE", json.readTree(revDeleted.body()).get("code").asText());

        // Progress & history still intact
        assertEquals(200, send("GET", "/progress/me", learner, null, null).statusCode());
        HttpResponse<String> history = send("GET", "/reviews/history", learner, null, null);
        assertEquals(200, history.statusCode());
        assertTrue(json.readTree(history.body()).get("items").size() >= 1);
    }

    @Test
    void deckAndUserCardQuotasEnforcedAtBoundaryAndUnderConcurrency() throws Exception {
        UUID teacherId = UUID.randomUUID();
        String teacher = token(teacherId, "TEACHER");
        UUID deckId = UUID.fromString(createDeck(teacher).get("deck").get("deckId").asText());

        // Seed 998 active cards
        seedCards(deckId, 998, 1);

        // 4 concurrent threads try to add 1 card each -> at most 2 succeed (1000 cap)
        CountDownLatch ready = new CountDownLatch(4);
        CountDownLatch go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                final int idx = i;
                tasks.add(() -> {
                    ready.countDown();
                    assertTrue(go.await(5, TimeUnit.SECONDS));
                    return send("POST", "/decks/" + deckId + "/cards", teacher, null,
                            String.format("""
                                    {"englishWord":"race%d"}
                                    """, idx)).statusCode();
                });
            }
            var futures = tasks.stream().map(pool::submit).toList();
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            int created = 0;
            int quota = 0;
            for (var f : futures) {
                int code = f.get(15, TimeUnit.SECONDS);
                if (code == 201) created++;
                else if (code == 409) quota++;
            }
            assertEquals(2, created);
            assertEquals(2, quota);
        }

        // Now at 1000: 1001st -> 409 QUOTA_EXCEEDED
        HttpResponse<String> overDeck = send("POST", "/decks/" + deckId + "/cards", teacher, null, """
                {"englishWord":"over1000"}
                """);
        assertEquals(409, overDeck.statusCode());
        assertEquals("QUOTA_EXCEEDED", json.readTree(overDeck.body()).get("code").asText());

        // User 10,000 quota: seed 9,000 more cards in another deck (total 10,000)
        UUID deck2 = UUID.fromString(createDeck(teacher).get("deck").get("deckId").asText());
        seedCards(deck2, 9000, 1);
        // Create 10001st in a 3rd deck -> 409 QUOTA_EXCEEDED (limit 10000)
        UUID deck3 = UUID.fromString(createDeck(teacher).get("deck").get("deckId").asText());
        HttpResponse<String> overUser = send("POST", "/decks/" + deck3 + "/cards", teacher, null, """
                {"englishWord":"over10000"}
                """);
        assertEquals(409, overUser.statusCode());
        JsonNode err = json.readTree(overUser.body());
        assertEquals("QUOTA_EXCEEDED", err.get("code").asText());
        assertEquals(10000, err.get("details").get("limit").asInt());
    }

    private void seedCards(UUID deckId, int count, int startPos) {
        Timestamp now = Timestamp.from(Instant.now());
        List<Object[]> batch = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            batch.add(new Object[]{
                    UUID.randomUUID(), deckId, startPos + i, "word" + (startPos + i),
                    "", "", "", "", "", now, now
            });
        }
        jdbc.batchUpdate("""
                INSERT INTO flashcards (card_id, deck_id, position, english_word, ipa, part_of_speech,
                    vietnamese_meaning, example_sentence_en, example_sentence_vi, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, batch);
    }

    private JsonNode createDeck(String token) throws Exception {
        HttpResponse<String> res = send("POST", "/decks", token, null, DECK_METADATA);
        assertEquals(201, res.statusCode());
        return json.readTree(res.body());
    }

    private JsonNode createCard(String token, UUID deckId, String body) throws Exception {
        HttpResponse<String> res = send("POST", "/decks/" + deckId + "/cards", token, null, body);
        assertEquals(201, res.statusCode());
        return json.readTree(res.body());
    }

    private HttpResponse<String> send(String method, String path, String token, String ifMatch, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/ms/v1/vocabulary" + path))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token);
        if (ifMatch != null) builder.header("If-Match", ifMatch);
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String token(UUID userId, String role) {
        return tokens.issue(userId, role);
    }
}
