package com.toeic.vocabulary.entrypoints;

import static org.junit.jupiter.api.Assertions.*;

import com.toeic.vocabulary.adapters.security.TokenService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "auth.jwt-secret=vocabulary-deck-management-fixture-secret-only",
        "services.internal-key=vocabulary-deck-fixture-internal-key",
        "toeic.vocabulary.outbox.enabled=false"
})
class VocabularyDeckManagementDatabaseIT {
    private static final String METADATA = """
            {"title":"Contracts","description":"Vocabulary notes","category":"OTHER","cefrLevel":"B2"}
            """;
    private static final String RIGHTS = """
            {"license":"OWNER_CREATED","authorAttribution":"Author","rightsConfirmed":true}
            """;
    private static final String EDIT = "{\"title\":\"Updated\"}";
    private static final String DECKS = "/decks";

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TokenService tokens;
    @Autowired private ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry properties) {
        String url = System.getenv("TOEIC_VOCAB_TEST_DB_URL");
        assertNotNull(url, "PostgreSQL fixture URL is required");
        String schema = "vocab_management_" + UUID.randomUUID().toString().replace("-", "");
        properties.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema);
        properties.add("spring.datasource.username", () -> System.getenv("TOEIC_VOCAB_TEST_DB_USER"));
        properties.add("spring.datasource.password", () -> System.getenv("TOEIC_VOCAB_TEST_DB_PASSWORD"));
        properties.add("spring.flyway.schemas", () -> schema);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> schema);
    }

    @Test
    void transitionsUseVersionWriteAuditAndPreserveCards() throws Exception {
        String teacher = token("TEACHER");
        UUID deck = create(teacher);
        UUID card = card(deck, "lifecyclefixture");

        error(request(teacher, "POST", route(deck, "unpublish"), "0", null), 409, "INVALID_STATE_TRANSITION");
        error(request(teacher, "PATCH", route(deck, null), null, EDIT), 428, "IF_MATCH_REQUIRED");
        error(request(teacher, "PATCH", route(deck, null), "invalid", EDIT), 400, "VALIDATION_ERROR");
        error(request(teacher, "PATCH", route(deck, null), "7", EDIT), 409, "STALE_VERSION");
        var edited = request(teacher, "PATCH", route(deck, null), "\"0\"", EDIT);
        assertEquals("\"1\"", edited.headers().firstValue("ETag").orElseThrow());
        assertEquals("Updated", body(edited, 200).get("deck").get("title").asText());
        transition(teacher, deck, "publish", "1", RIGHTS, "ACTIVE", "PUBLIC");
        error(request(teacher, "POST", route(deck, "publish"), "2", RIGHTS), 409, "INVALID_STATE_TRANSITION");
        transition(teacher, deck, "archive", "2", null, "ARCHIVED", "PUBLIC");
        transition(teacher, deck, "unarchive", "3", null, "ACTIVE", "PUBLIC");
        transition(teacher, deck, "unpublish", "4", null, "ACTIVE", "PRIVATE");
        assertEquals(204, request(teacher, "DELETE", route(deck, null), "5", null).statusCode());
        assertTrue(contains(body(request(teacher, "GET", DECKS + "/mine?status=DELETED", null, null), 200), deck));
        transition(teacher, deck, "restore", "6", null, "ACTIVE", "PRIVATE");

        assertEquals(List.of("PUBLISH", "ARCHIVE", "UNARCHIVE", "UNPUBLISH", "DELETE", "RESTORE"),
                jdbc.queryForList("SELECT action FROM deck_audit WHERE deck_id = ? ORDER BY audit_id",
                        String.class, deck));
        assertEquals(List.of("ACTIVE/PRIVATE>ACTIVE/PUBLIC", "ACTIVE/PUBLIC>ARCHIVED/PUBLIC",
                        "ARCHIVED/PUBLIC>ACTIVE/PUBLIC", "ACTIVE/PUBLIC>ACTIVE/PRIVATE",
                        "ACTIVE/PRIVATE>DELETED/PRIVATE", "DELETED/PRIVATE>ACTIVE/PRIVATE"),
                jdbc.queryForList("""
                        SELECT from_status || '/' || from_visibility || '>' || to_status || '/' || to_visibility
                        FROM deck_audit WHERE deck_id = ? ORDER BY audit_id
                        """, String.class, deck));
        assertEquals(6, jdbc.queryForObject("""
                SELECT count(*) FROM deck_audit WHERE deck_id = ? AND actor_role = 'TEACHER'
                    AND actor_id = (SELECT owner_id FROM decks WHERE deck_id = ?) AND at IS NOT NULL
                """, Integer.class, deck, deck));
        assertEquals(card, jdbc.queryForObject("SELECT card_id FROM flashcards WHERE deck_id = ?", UUID.class, deck));
    }

    @Test
    void privateIdorLearnerPublishAndAdminSystemRules() throws Exception {
        String teacher = token("TEACHER");
        String other = token("TEACHER");
        String learner = token("LEARNER");
        String admin = token("ADMIN");
        UUID deck = create(teacher);
        for (String actor : List.of(other, admin)) {
            error(request(actor, "GET", route(deck, null), null, null), 404, "DECK_NOT_FOUND");
            error(request(actor, "PATCH", route(deck, null), "0", EDIT), 404, "DECK_NOT_FOUND");
            error(request(actor, "DELETE", route(deck, null), "0", null), 404, "DECK_NOT_FOUND");
            error(request(actor, "POST", route(deck, "publish"), "0", RIGHTS), 404, "DECK_NOT_FOUND");
        }
        UUID learnerDeck = create(learner);
        card(learnerDeck, "learnerpublishfixture");
        error(request(learner, "POST", route(learnerDeck, "publish"), "0", RIGHTS), 403, "PUBLISH_NOT_ALLOWED");
        String systemBody = METADATA.strip().replace("}", ",\"system\":true}");
        error(request(teacher, "POST", DECKS, null, systemBody), 403, "FORBIDDEN");
        UUID system = deckId(body(request(admin, "POST", DECKS, null, systemBody), 201));
        card(system, "systempublishfixture");
        body(request(admin, "PATCH", route(system, null), "0", EDIT), 200);
        transition(admin, system, "publish", "1", RIGHTS, "ACTIVE", "PUBLIC");
        transition(admin, system, "unpublish", "2", null, "ACTIVE", "PRIVATE");
        assertEquals(204, request(admin, "DELETE", route(system, null), "3", null).statusCode());
    }

    static Stream<Arguments> permissions() {
        return Stream.of(
                Arguments.of("ACTIVE", "PUBLIC", true, true, true,  true, true, true),
                Arguments.of("ACTIVE", "PRIVATE", false, false, false, false, false, false),
                Arguments.of("ARCHIVED", "PUBLIC", true, true, false, false, true, false),
                Arguments.of("ARCHIVED", "PRIVATE", false, false, false, false, false, false),
                Arguments.of("DELETED", "PUBLIC", true, false, false, false, false, false),
                Arguments.of("DELETED", "PRIVATE", false, false, false, false, false, false),
                Arguments.of("REMOVED", "PUBLIC", true, true, false, false, false, false),
                Arguments.of("REMOVED", "PRIVATE", false, false, false, false, false, false)
        );
    }

    @ParameterizedTest
    @MethodSource("permissions")
    void appliesReadStudyAndEditMatrix(String status, String visibility,
                                      boolean adminReads, boolean priorReads, boolean newcomerReads,
                                      boolean adminStudies, boolean priorStudies, boolean newcomerStudies) throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID priorId = UUID.randomUUID();
        String owner = tokens.issue(ownerId, "TEACHER");
        String prior = tokens.issue(priorId, "LEARNER");
        String newcomer = token("LEARNER");
        String admin = token("ADMIN");
        UUID deck = create(owner);
        UUID card = card(deck, "matrixfixture");
        jdbc.update("""
                INSERT INTO learner_card_progress (progress_id, learner_id, card_id, state, due_at, last_reviewed_at)
                VALUES (gen_random_uuid(), ?, ?, 'NEW', now() - interval '1 hour', now())
                """, priorId, card);
        jdbc.update("""
                UPDATE decks SET status = ?, visibility = ?, published = (? = 'ACTIVE' AND ? = 'PUBLIC'),
                    deleted_at = now(), removed_reason_code = 'OTHER' WHERE deck_id = ?
                """, status, visibility, status, visibility, deck);

        boolean ownerStudies = status.equals("ACTIVE") || status.equals("ARCHIVED");
        JsonNode ownerDetail = body(request(owner, "GET", route(deck, null), null, null), 200);
        if (status.equals("REMOVED")) {
            assertEquals("OTHER", ownerDetail.get("deck").get("removedReasonCode").asText());
            assertEquals(0, ownerDetail.get("cards").size());
        }
        assertEquals(ownerStudies ? 200 : 404, request(owner, "GET", queue(deck), null, null).statusCode());
        assertEquals(ownerStudies ? 200 : 404, request(owner, "PATCH", route(deck, null), "0", EDIT).statusCode());
        for (var cell : List.of(new Cell(admin, adminReads, adminStudies), new Cell(prior, priorReads, priorStudies),
                new Cell(newcomer, newcomerReads, newcomerStudies))) {
            var detail = request(cell.token(), "GET", route(deck, null), null, null);
            assertEquals(cell.read() ? 200 : 404, detail.statusCode());
            if (cell.read() && status.equals("REMOVED") && !cell.token().equals(admin)) {
                var redacted = body(detail, 200);
                assertEquals(0, redacted.get("cards").size());
                assertEquals("Deck removed", redacted.get("deck").get("title").asText());
                assertTrue(redacted.get("deck").get("removedReasonCode").isNull());
            }
            assertEquals(404, request(cell.token(), "PATCH", route(deck, null), "1", EDIT).statusCode());
            assertEquals(cell.study() ? 200 : 404, request(cell.token(), "GET", queue(deck), null, null).statusCode());
            assertEquals(cell.study() ? 200 : 409, request(cell.token(), "POST", "/reviews", null, review(card)).statusCode());
        }
    }

    @ParameterizedTest
    @CsvSource({
            "ACTIVE,PRIVATE,publish archive delete", "ACTIVE,PUBLIC,unpublish archive delete",
            "ARCHIVED,PRIVATE,unarchive delete", "ARCHIVED,PUBLIC,unarchive delete",
            "DELETED,PRIVATE,restore", "DELETED,PUBLIC,restore",
            "REMOVED,PRIVATE,none", "REMOVED,PUBLIC,none"
    })
    void lifecycleTransitionTable(String status, String visibility, String allowed) throws Exception {
        String owner = token("TEACHER");
        List<String> permitted = List.of(allowed.split(" "));
        for (String action : List.of("publish", "unpublish", "archive", "unarchive", "delete", "restore")) {
            UUID deck = create(owner);
            card(deck, "transitionsfixture");
            jdbc.update("""
                    UPDATE decks SET status = ?, visibility = ?, published = (? = 'ACTIVE' AND ? = 'PUBLIC'),
                        deleted_at = CASE WHEN ? = 'DELETED' THEN now() END WHERE deck_id = ?
                    """, status, visibility, status, visibility, status, deck);
            boolean delete = action.equals("delete");
            var result = request(owner, delete ? "DELETE" : "POST", route(deck, delete ? null : action),
                    "0", action.equals("publish") ? RIGHTS : null);
            if (permitted.contains(action)) {
                assertEquals(delete ? 204 : 200, result.statusCode(), action + " " + result.body());
                assertEquals(1, auditCount(deck));
            } else {
                error(result, 409, "INVALID_STATE_TRANSITION");
                assertEquals(0, auditCount(deck));
                assertEquals(0, version(deck));
            }
        }
    }

    @Test
    void rejectsInvalidPublicationAndExpiredRestoration() throws Exception {
        String teacher = token("TEACHER");
        UUID deck = create(teacher);
        String publish = route(deck, "publish");
        error(request(teacher, "POST", publish, "0", RIGHTS), 409, "DECK_EMPTY");
        card(deck, "validationfixture");
        error(request(teacher, "POST", publish, "0", "{}"), 400, "LICENSE_REQUIRED");
        error(request(teacher, "POST", publish, "0", RIGHTS.replace("true", "false")), 400, "RIGHTS_NOT_CONFIRMED");
        jdbc.update("UPDATE decks SET copied_from_deck_id = gen_random_uuid() WHERE deck_id = ?", deck);
        error(request(teacher, "POST", publish, "0", RIGHTS), 409, "COPY_NOT_PUBLISHABLE");
        assertEquals(204, request(teacher, "DELETE", route(deck, null), "0", null).statusCode());
        jdbc.update("UPDATE decks SET deleted_at = now() - interval '31 days' WHERE deck_id = ?", deck);
        error(request(teacher, "POST", route(deck, "restore"), "1", null), 409, "RESTORE_WINDOW_EXPIRED");
        jdbc.update("UPDATE decks SET deleted_at = now(), removed_at = now() WHERE deck_id = ?", deck);
        error(request(teacher, "POST", route(deck, "restore"), "1", null), 409, "RESTORE_WINDOW_EXPIRED");
    }

    @Test
    void concurrentTransitionsWithSameVersionPermitExactlyOneCommit() throws Exception {
        String teacher = token("TEACHER");
        UUID deck = create(teacher);
        assertEquals(List.of(200, 409), race(() -> request(teacher, "POST", route(deck, "archive"), "0", null)));
        assertEquals(1, auditCount(deck));
        assertEquals(1, version(deck));
    }

    @Test
    void failedAuditOrFailedDeckWriteRollsBackBothSides() throws Exception {
        String teacher = token("TEACHER");
        UUID deck = create(teacher);
        jdbc.execute("ALTER TABLE deck_audit ADD CONSTRAINT fail_audit_test CHECK (action <> 'ARCHIVE') NOT VALID");
        try {
            assertEquals(500, request(teacher, "POST", route(deck, "archive"), "0", null).statusCode());
            assertEquals(0, version(deck));
            assertEquals(0, auditCount(deck));
        } finally {
            jdbc.execute("ALTER TABLE deck_audit DROP CONSTRAINT fail_audit_test");
        }
        jdbc.execute("ALTER TABLE decks ADD CONSTRAINT fail_deck_test CHECK (status <> 'ARCHIVED') NOT VALID");
        try {
            assertEquals(500, request(teacher, "POST", route(deck, "archive"), "0", null).statusCode());
            assertEquals(0, version(deck));
            assertEquals(0, auditCount(deck));
        } finally {
            jdbc.execute("ALTER TABLE decks DROP CONSTRAINT fail_deck_test");
        }
    }

    @ParameterizedTest
    @CsvSource({"LEARNER,50", "TEACHER,200"})
    void quotaSerializesConcurrentCreatesAndReleasesOnDelete(String role, int limit) throws Exception {
        UUID owner = UUID.randomUUID();
        String token = tokens.issue(owner, role);
        jdbc.update("""
                INSERT INTO decks (deck_id, slug, title, description, category, cefr_level,
                    published, visibility, display_order, owner_id)
                SELECT gen_random_uuid(), gen_random_uuid()::text, 'Quota fixture', '', 'OTHER', 'B1',
                    false, 'PRIVATE', 1000, ? FROM generate_series(1, ?)
                """, owner, limit - 1);
        assertEquals(List.of(201, 409), race(() -> request(token, "POST", DECKS, null, METADATA)));
        var quota = body(request(token, "POST", DECKS, null, METADATA), 409);
        assertEquals("QUOTA_EXCEEDED", quota.get("code").asText());
        assertEquals(limit, quota.get("details").get("limit").asInt());
        assertEquals(limit, quota.get("details").get("current").asInt());
        UUID first = jdbc.queryForObject("SELECT deck_id FROM decks WHERE owner_id = ? LIMIT 1", UUID.class, owner);
        assertEquals(204, request(token, "DELETE", route(first, null), "0", null).statusCode());
        create(token);
        error(request(token, "POST", route(first, "restore"), "1", null), 409, "QUOTA_EXCEEDED");
    }

    @Test
    void sharedPublicLibraryExcludesHiddenDecksAndCards() throws Exception {
        String teacher = token("TEACHER");
        String learner = token("LEARNER");
        UUID deck = create(teacher);
        UUID card = card(deck, "libraryfixture");
        assertHidden(learner, deck, card, "libraryfixture");

        transition(teacher, deck, "publish", "0", RIGHTS, "ACTIVE", "PUBLIC");
        assertTrue(contains(list(learner, "PUBLIC"), deck));
        assertTrue(contains(list(teacher, "MINE"), deck));
        assertFalse(contains(list(learner, "MINE"), deck));
        body(request(learner, "GET", "/lookup?word=libraryfixture", null, null), 200);
        UUID savedDeck = UUID.fromString(body(request(learner, "POST", "/saved-cards", null,
                "{\"cardId\":\"" + card + "\"}"), 201).get("savedDeckId").asText());
        assertSavedCount(learner, savedDeck, 1);

        transition(teacher, deck, "unpublish", "1", null, "ACTIVE", "PRIVATE");
        assertHidden(learner, deck, card, "libraryfixture");
        assertSavedCount(learner, savedDeck, 0);
        transition(teacher, deck, "publish", "2", RIGHTS, "ACTIVE", "PUBLIC");
        assertSavedCount(learner, savedDeck, 1);
        transition(teacher, deck, "archive", "3", null, "ARCHIVED", "PUBLIC");
        assertHidden(learner, deck, card, "libraryfixture");
        assertSavedCount(learner, savedDeck, 0);

        transition(teacher, deck, "unarchive", "4", null, "ACTIVE", "PUBLIC");
        jdbc.update("UPDATE flashcards SET deleted_at = now() WHERE card_id = ?", card);
        assertSavedCount(learner, savedDeck, 0);
        error(request(learner, "GET", "/lookup?word=libraryfixture", null, null), 404, "WORD_NOT_FOUND");
        error(request(learner, "POST", "/saved-cards", null, "{\"cardId\":\"" + card + "\"}"), 404, "CARD_NOT_FOUND");
        error(request(learner, "POST", "/reviews", null, review(card)), 409, "DECK_UNAVAILABLE");
        assertEquals(0, body(request(learner, "GET", queue(deck), null, null), 200).get("cards").size());

        jdbc.update("UPDATE flashcards SET deleted_at = NULL WHERE card_id = ?", card);
        assertEquals(204, request(teacher, "DELETE", route(deck, null), "5", null).statusCode());
        assertHidden(learner, deck, card, "libraryfixture");
        jdbc.update("UPDATE decks SET status = 'REMOVED' WHERE deck_id = ?", deck);
        assertHidden(learner, deck, card, "libraryfixture");
    }

    @Test
    void validatesPlainTextAndPagination() throws Exception {
        String learner = token("LEARNER");
        error(request(learner, "POST", DECKS, null, METADATA.replace("Contracts", "<b>Contracts</b>")),
                400, "VALIDATION_ERROR");
        error(request(learner, "POST", DECKS, null, METADATA.replace("Contracts", "a".repeat(161))),
                400, "VALIDATION_ERROR");
        error(request(learner, "POST", DECKS, null, METADATA.replace("Contracts", "bad\\nstring")),
                400, "VALIDATION_ERROR");
        UUID first = create(learner);
        UUID second = create(learner);
        var page1 = body(request(learner, "GET", DECKS + "?scope=MINE&category=OTHER&page=0&size=1", null, null), 200);
        var page2 = body(request(learner, "GET", DECKS + "?scope=MINE&category=OTHER&page=1&size=1", null, null), 200);
        assertEquals(1, page1.size());
        assertEquals(1, page2.size());
        assertEquals(!contains(page1, first), contains(page2, first));
        assertEquals(!contains(page1, second), contains(page2, second));
        error(request(learner, "GET", DECKS + "?size=101", null, null), 400, "VALIDATION_FAILED");
    }

    private void assertHidden(String learner, UUID deck, UUID card, String word) throws Exception {
        assertFalse(contains(list(learner, "PUBLIC"), deck));
        error(request(learner, "GET", route(deck, null), null, null), 404, "DECK_NOT_FOUND");
        error(request(learner, "GET", "/lookup?word=" + word, null, null), 404, "WORD_NOT_FOUND");
        error(request(learner, "POST", "/saved-cards", null, "{\"cardId\":\"" + card + "\"}"), 404, "CARD_NOT_FOUND");
        error(request(learner, "GET", queue(deck), null, null), 404, "DECK_NOT_FOUND");
    }

    private void assertSavedCount(String learner, UUID savedDeck, int count) throws Exception {
        assertEquals(count, body(request(learner, "GET", route(savedDeck, null), null, null), 200).get("cards").size());
        assertEquals(count, body(request(learner, "GET", queue(savedDeck), null, null), 200).get("cards").size());
    }

    private List<Integer> race(Callable<HttpResponse<String>> request) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        Callable<Integer> contender = () -> {
            ready.countDown();
            assertTrue(start.await(5, TimeUnit.SECONDS));
            return request.call().statusCode();
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(contender);
            var second = executor.submit(contender);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            return Stream.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)).sorted().toList();
        }
    }

    private String token(String role) {
        return tokens.issue(UUID.randomUUID(), role);
    }

    private UUID create(String token) throws Exception {
        return deckId(body(request(token, "POST", DECKS, null, METADATA), 201));
    }

    private UUID card(UUID deck, String word) {
        return jdbc.queryForObject("""
                INSERT INTO flashcards (card_id, deck_id, position, english_word, ipa, part_of_speech,
                    vietnamese_meaning, example_sentence_en, example_sentence_vi)
                VALUES (gen_random_uuid(), ?, 1, ?, '', '', 'meaning', '', '') RETURNING card_id
                """, UUID.class, deck, word);
    }

    private int auditCount(UUID deck) {
        return jdbc.queryForObject("SELECT count(*) FROM deck_audit WHERE deck_id = ?", Integer.class, deck);
    }

    private long version(UUID deck) {
        return jdbc.queryForObject("SELECT version FROM decks WHERE deck_id = ?", Long.class, deck);
    }

    private void transition(String token, UUID deck, String action, String match, String payload,
                            String status, String visibility) throws Exception {
        var result = body(request(token, "POST", route(deck, action), match, payload), 200).get("deck");
        assertEquals(status, result.get("status").asText());
        assertEquals(visibility, result.get("visibility").asText());
    }

    private JsonNode list(String token, String scope) throws Exception {
        return body(request(token, "GET", DECKS + "?scope=" + scope, null, null), 200);
    }

    private static boolean contains(JsonNode decks, UUID deck) {
        for (JsonNode node : decks) {
            if (deck.toString().equals(node.get("deckId").asText())) return true;
        }
        return false;
    }

    private static UUID deckId(JsonNode json) {
        return UUID.fromString(json.get("deck").get("deckId").asText());
    }

    private static String route(UUID deck, String action) {
        return DECKS + "/" + deck + (action == null ? "" : "/" + action);
    }

    private static String queue(UUID deck) {
        return "/reviews/queue?deckId=" + deck;
    }

    private static String review(UUID card) {
        return """
                {"requestId":"%s","cardId":"%s","rating":"GOOD","expectedVersion":0}
                """.formatted(UUID.randomUUID(), card);
    }

    private HttpResponse<String> request(String token, String method, String path, String match, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ms/v1/vocabulary" + path))
                .timeout(Duration.ofSeconds(15)).header("Authorization", "Bearer " + token);
        if (match != null) request.header("If-Match", match);
        if (body != null) request.header("Content-Type", "application/json");
        return http.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode body(HttpResponse<String> response, int expected) throws Exception {
        assertEquals(expected, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private void error(HttpResponse<String> response, int expected, String code) throws Exception {
        assertEquals(code, body(response, expected).get("code").asText());
    }

    private record Cell(String token, boolean read, boolean study) {}
}
