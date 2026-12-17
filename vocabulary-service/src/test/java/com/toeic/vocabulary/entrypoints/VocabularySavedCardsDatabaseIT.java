package com.toeic.vocabulary.entrypoints;

import static org.junit.jupiter.api.Assertions.*;

import com.toeic.vocabulary.adapters.security.TokenService;
import com.toeic.vocabulary.core.VocabularyApplicationService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@EnabledIfEnvironmentVariable(named = "TOEIC_VOCAB_TEST_DB_URL", matches = "jdbc:postgresql:.*")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "auth.jwt-secret=phase3b-fixture-key-for-isolated-vocabulary-tests",
        "services.internal-key=phase3b-fixture-internal-key",
        "toeic.vocabulary.outbox.enabled=false"
})
class VocabularySavedCardsDatabaseIT {
    @LocalServerPort private int port;
    @Autowired private TokenService tokens;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private VocabularyApplicationService service;
    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry properties) {
        String url = System.getenv("TOEIC_VOCAB_TEST_DB_URL");
        String user = System.getenv("TOEIC_VOCAB_TEST_DB_USER");
        String password = System.getenv("TOEIC_VOCAB_TEST_DB_PASSWORD");
        String schema = "vocab_saved_" + UUID.randomUUID().toString().replace("-", "");
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();
        properties.add("spring.datasource.url",
                () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> password);
        properties.add("spring.flyway.schemas", () -> schema);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> schema);
    }

    @Test
    void saveContractAndRole() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID card = seedCard();
        error(save(null, card), 401, "UNAUTHORIZED");
        error(save("invalid", card), 401, "UNAUTHORIZED");
        error(save(tokens.issue(learner, "TEACHER"), card), 403, "FORBIDDEN");
        error(save(tokens.issue(learner, "ADMIN"), card), 403, "FORBIDDEN");
        error(request(token, "/saved-cards", "{}"), 400, "VALIDATION_FAILED");
        error(save(token, UUID.randomUUID()), 404, "CARD_NOT_FOUND");
        JsonNode first = body(save(token, card), 201);
        assertEquals(Set.of("cardId", "savedDeckId", "saved"), Set.copyOf(first.propertyNames()));
        assertEquals(card.toString(), first.get("cardId").asText());
        assertTrue(first.get("saved").asBoolean());
        assertEquals(first, body(save(token, card), 200));
        assertEquals(0, count("learner_card_progress", learner));
        assertEquals(0, count("review_logs", learner));
        assertEquals(0, jdbc.queryForObject("""
                SELECT count(*) FROM outbox_events WHERE payload->>'learnerId' = ?
                """, Integer.class, learner.toString()));
    }

    @Test
    void concurrentDuplicatesCreateOneLink() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID card = seedCard();
        List<Integer> statuses = parallel(Collections.nCopies(8, card), id -> save(token, id).statusCode());
        assertEquals(1, Collections.frequency(statuses, 201));
        assertEquals(7, Collections.frequency(statuses, 200));
        assertEquals(1, count("learner_saved_cards", learner));
        assertEquals(1, count("learner_saved_decks", learner));
    }

    @Test
    void quotaSerializesConcurrentInsertsAndAcceptsDuplicatesAtLimit() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID seed = seedCard();
        body(save(token, seed), 201);
        UUID deck = sourceDeck(seed);
        List<UUID> inserted = jdbc.queryForList("""
                INSERT INTO flashcards (card_id, deck_id, english_word, vietnamese_meaning, position,
                                        ipa, part_of_speech, example_sentence_en, example_sentence_vi)
                SELECT gen_random_uuid(), ?, 'quotafixture', 'fixture', 10000 + n, '', '', '', ''
                FROM generate_series(1, 1004) n ORDER BY n
                RETURNING card_id
                """, UUID.class, deck);
        jdbc.update("""
                INSERT INTO learner_saved_cards (learner_id, card_id, saved_at)
                SELECT ?, card_id, now() FROM flashcards WHERE deck_id = ? AND position BETWEEN 10001 AND 10998
                """, learner, deck);
        var candidates = jdbc.queryForList("""
                SELECT card_id FROM flashcards WHERE deck_id = ? AND position > 10998
                """, UUID.class, deck);
        assertEquals(1004, inserted.size());
        List<Integer> statuses = parallel(candidates, id -> save(token, id).statusCode());
        assertEquals(1, Collections.frequency(statuses, 201));
        assertEquals(5, Collections.frequency(statuses, 409));
        assertEquals(1000, count("learner_saved_cards", learner));
        body(save(token, seed), 200);
        var refused = candidates.stream().filter(id -> jdbc.queryForObject("""
                SELECT count(*) FROM learner_saved_cards WHERE learner_id = ? AND card_id = ?
                """, Integer.class, learner, id) == 0).findFirst().orElseThrow();
        JsonNode quota = error(save(token, refused), 409, "QUOTA_EXCEEDED").get("details");
        assertEquals(1000, quota.get("limit").asInt());
        assertEquals(1000, quota.get("current").asInt());
    }

    @Test
    void savedDeckCanOnlyBeReadByItsLearner() throws Exception {
        UUID learner = UUID.randomUUID();
        String owner = tokens.issue(learner, "LEARNER");
        String other = tokens.issue(UUID.randomUUID(), "LEARNER");
        String teacher = tokens.issue(learner, "TEACHER");
        String deck = body(save(owner, seedCard()), 201).get("savedDeckId").asText();
        assertTrue(body(request(owner, "/decks/" + deck, null), 200).get("deck").get("isSystemGenerated").asBoolean());
        for (String path : List.of("/decks/" + deck, "/reviews/queue?deckId=" + deck, "/reviews/history?deckId=" + deck)) {
            error(request(other, path, null), 404, "DECK_NOT_FOUND");
            error(request(teacher, path, null), 404, "DECK_NOT_FOUND");
        }
        assertTrue(request(owner, "/decks", null).body().contains(deck));
        assertFalse(request(owner, "/decks?category=BUSINESS", null).body().contains(deck));
        assertFalse(request(other, "/decks", null).body().contains(deck));
        assertFalse(request(teacher, "/progress/me", null).body().contains(deck));
    }

    @Test
    void lookupPrioritizesCallerSavedCard() throws Exception {
        UUID original = seedCard();
        String word = jdbc.queryForObject("SELECT english_word FROM flashcards WHERE card_id = ?", String.class, original);
        UUID duplicate = addCard(word);
        String owner = tokens.issue(UUID.randomUUID(), "LEARNER");
        String other = tokens.issue(UUID.randomUUID(), "LEARNER");
        body(save(owner, duplicate), 201);
        JsonNode preferred = body(request(owner, "/lookup?word=" + word, null), 200);
        assertEquals(duplicate.toString(), preferred.get("cardId").asText());
        assertTrue(preferred.get("saved").asBoolean());
        JsonNode ordinary = body(request(other, "/lookup?word=" + word, null), 200);
        assertEquals(original.toString(), ordinary.get("cardId").asText());
        assertFalse(ordinary.get("saved").asBoolean());
    }

    @Test
    void reviewsShareSourceProgressAndHistoryAcrossUnpublishAndRestore() throws Exception {
        UUID learner = UUID.randomUUID();
        String token = tokens.issue(learner, "LEARNER");
        UUID reviewed = addCard("savedreviewed");
        UUID source = sourceDeck(reviewed);
        UUID fresh = addCard(source, "savedfresh", 2);
        body(request(token, "/reviews", review(reviewed, 0)), 200);
        jdbc.update("UPDATE learner_card_progress SET due_at = now() - interval '1 day' WHERE learner_id = ?", learner);
        JsonNode before = body(request(token, "/progress/me", null), 200);
        String savedDeck = body(save(token, fresh), 201).get("savedDeckId").asText();
        body(save(token, reviewed), 201);
        String queue = "/reviews/queue?deckId=" + savedDeck;
        String history = "/reviews/history?deckId=" + savedDeck;
        JsonNode savedQueue = body(request(token, queue, null), 200);
        assertEquals(1, savedQueue.get("dueCountTotal").asInt());
        assertEquals(1, savedQueue.get("newCountTotal").asInt());
        JsonNode due = savedQueue.get("cards").get(0);
        assertEquals(reviewed.toString(), due.get("cardId").asText());
        assertEquals(savedDeck, due.get("deckId").asText());
        assertEquals("REVIEW", due.get("currentState").asText());
        assertEquals(1, due.get("version").asInt());
        assertEquals(fresh.toString(), savedQueue.get("cards").get(1).get("cardId").asText());
        assertEquals(0, savedQueue.get("cards").get(1).get("version").asInt());
        assertEquals(1, body(request(token, queue + "&limit=1", null), 200).get("cards").size());
        JsonNode after = body(request(token, "/progress/me", null), 200);
        for (String field : List.of("totalCards", "newCards", "reviewCards", "dueCards")) {
            assertEquals(before.get(field), after.get(field), field);
        }
        JsonNode totalQueue = body(request(token, "/reviews/queue?limit=50", null), 200);
        assertEquals(before.get("newCards"), totalQueue.get("newCountTotal"));
        assertEquals(1, totalQueue.get("dueCountTotal").asInt());
        Set<String> queued = new HashSet<>();
        for (JsonNode item : totalQueue.get("cards")) {
            assertTrue(queued.add(item.get("cardId").asText()), "Duplicate source card in the global queue");
        }
        String firstReview = review(fresh, 0);
        assertFalse(body(request(token, "/reviews", firstReview), 200).get("idempotentReplay").asBoolean());
        assertTrue(body(request(token, "/reviews", firstReview), 200).get("idempotentReplay").asBoolean());
        assertEquals(2, count("review_logs", learner));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM outbox_events
                WHERE payload->>'learnerId' = ? AND payload->'payload'->>'cardId' = ?
                  AND event_type = 'vocab.review.completed.v1'
                """, Integer.class, learner.toString(), fresh.toString()));
        assertEquals(source.toString(), body(request(token, history, null), 200).get("items").get(0).get("deckId").asText());
        jdbc.update("UPDATE decks SET published = false, visibility = 'PRIVATE' WHERE deck_id = ?", source);
        assertEquals(0, body(request(token, queue, null), 200).get("cards").size());
        assertEquals(0, body(request(token, "/decks/" + savedDeck, null), 200).get("cards").size());
        error(save(token, reviewed), 404, "CARD_NOT_FOUND");
        error(request(token, "/reviews", review(reviewed, 1)), 409, "DECK_UNAVAILABLE");
        for (String path : List.of(history, "/reviews/history")) {
            JsonNode hidden = body(request(token, path, null), 200).get("items").get(1);
            assertTrue(hidden.get("englishWord").isNull());
            assertTrue(hidden.get("deckTitle").isNull());
            assertEquals(1, hidden.get("version").asInt());
        }
        jdbc.update("UPDATE decks SET published = true, visibility = 'PUBLIC' WHERE deck_id = ?", source);
        assertEquals(due, body(request(token, queue, null), 200).get("cards").get(0));
    }

    @Test
    void saveWaitsForLearnerAdvisoryLock() throws Exception {
        UUID learner = UUID.randomUUID();
        UUID card = seedCard();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        try (var workers = Executors.newSingleThreadExecutor()) {
            var pending = tx.execute(status -> {
                jdbc.queryForList("SELECT pg_advisory_xact_lock(('x' || substr(md5(?), 1, 16))::bit(64)::bigint)",
                        "saved-cards:" + learner);
                var operation = workers.submit(() -> service.saveCard(learner, card));
                awaitDatabaseWait("advisory", operation);
                return operation;
            });
            assertTrue(pending.get(10, TimeUnit.SECONDS).created());
        }
    }

    private void awaitDatabaseWait(String waitEvent, Future<?> operation) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        try {
            while (System.nanoTime() < deadline) {
                assertFalse(operation.isDone(), "Operation finished before the database lock was released");
                jdbc.queryForList("SELECT pg_stat_clear_snapshot()");
                if (Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                        WHERE datname = current_database() AND wait_event_type = 'Lock' AND wait_event = ?)
                        """, Boolean.class, waitEvent))) {
                    return;
                }
                Thread.sleep(25);
            }
            fail("Operation never waited on " + waitEvent);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
    }

    @Test
    void saveWaitsForPublishChangeAndRechecksSource() throws Exception {
        UUID learner = UUID.randomUUID();
        UUID card = addCard("publishrace");
        UUID deck = sourceDeck(card);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        try (var workers = Executors.newSingleThreadExecutor()) {
            Future<?> pending = tx.execute(status -> {
                jdbc.update("UPDATE decks SET published = false, visibility = 'PRIVATE' WHERE deck_id = ?", deck);
                var save = workers.submit(() -> service.saveCard(learner, card));
                awaitDatabaseWait("transactionid", save);
                return save;
            });
            assertInstanceOf(com.toeic.vocabulary.core.CardNotFoundException.class,
                    assertThrows(ExecutionException.class, () -> pending.get(10, TimeUnit.SECONDS)).getCause());
        }
        assertEquals(0, count("learner_saved_cards", learner));
    }

    @Test
    void reviewWaitsForPublishChangeAndRechecksSavedSource() throws Exception {
        UUID learner = UUID.randomUUID();
        UUID card = addCard("reviewrace");
        UUID deck = sourceDeck(card);
        assertTrue(service.saveCard(learner, card).created());
        var review = new com.toeic.vocabulary.core.VocabularyViews.SubmitReviewRequest(
                UUID.randomUUID(), card, com.toeic.vocabulary.core.ReviewRating.GOOD, 0L);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        try (var workers = Executors.newSingleThreadExecutor()) {
            var pending = tx.execute(status -> {
                jdbc.update("UPDATE decks SET published = false, visibility = 'PRIVATE' WHERE deck_id = ?", deck);
                var operation = workers.submit(() -> service.submitReview(learner, review));
                awaitDatabaseWait("transactionid", operation);
                return operation;
            });
            assertInstanceOf(com.toeic.vocabulary.core.DeckOperationException.class,
                    assertThrows(ExecutionException.class, () -> pending.get(10, TimeUnit.SECONDS)).getCause());
        }
        assertEquals(0, count("learner_card_progress", learner));
        assertEquals(0, count("review_logs", learner));
    }

    private UUID seedCard() {
        return jdbc.queryForObject("""
                SELECT f.card_id FROM flashcards f JOIN decks d ON d.deck_id = f.deck_id
                WHERE f.english_word = 'obligated' ORDER BY d.display_order LIMIT 1
                """, UUID.class);
    }

    private UUID sourceDeck(UUID cardId) {
        return jdbc.queryForObject("SELECT deck_id FROM flashcards WHERE card_id = ?", UUID.class, cardId);
    }

    private UUID addCard(String word) {
        UUID deck = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO decks (deck_id, slug, title, description, category, cefr_level, published, display_order)
                VALUES (?, ?, 'Saved card fixture', '', 'OFFICE', 'B1', true, 1000)
                """, deck, deck.toString());
        return addCard(deck, word, 1);
    }

    private UUID addCard(UUID deck, String word, int position) {
        return jdbc.queryForObject("""
                INSERT INTO flashcards (card_id, deck_id, english_word, vietnamese_meaning, position,
                                        ipa, part_of_speech, example_sentence_en, example_sentence_vi)
                VALUES (gen_random_uuid(), ?, ?, 'fixture', ?, '', '', '', '') RETURNING card_id
                """, UUID.class, deck, word, position);
    }

    private static String review(UUID card, int version) {
        return """
                {"cardId":"%s","requestId":"%s","rating":"GOOD","expectedVersion":%d}
                """.formatted(card, UUID.randomUUID(), version);
    }

    private int count(String table, UUID learner) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE learner_id = ?", Integer.class, learner);
    }

    private HttpResponse<String> save(String token, UUID card) throws Exception {
        return request(token, "/saved-cards", "{\"cardId\":\"" + card + "\"}");
    }

    private HttpResponse<String> request(String token, String path, String payload) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ms/v1/vocabulary" + path))
                .timeout(Duration.ofSeconds(15));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (payload != null) {
            builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload));
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode body(HttpResponse<String> response, int status) {
        assertEquals(status, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private JsonNode error(HttpResponse<String> response, int status, String code) {
        JsonNode value = body(response, status);
        assertEquals(Set.of("code", "message", "details"), Set.copyOf(value.propertyNames()));
        assertEquals(code, value.get("code").asText());
        return value;
    }

    private List<Integer> parallel(List<UUID> cards, SaveCall action) throws Exception {
        try (var workers = Executors.newFixedThreadPool(cards.size())) {
            var start = new CyclicBarrier(cards.size());
            List<Future<Integer>> futures = new ArrayList<>();
            for (UUID card : cards) {
                futures.add(workers.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return action.save(card);
                }));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(20, TimeUnit.SECONDS));
            }
            return statuses;
        }
    }

    @FunctionalInterface
    private interface SaveCall {
        int save(UUID card) throws Exception;
    }
}
