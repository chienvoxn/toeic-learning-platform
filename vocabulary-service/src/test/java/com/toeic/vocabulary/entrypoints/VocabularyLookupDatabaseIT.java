package com.toeic.vocabulary.entrypoints;

import static org.junit.jupiter.api.Assertions.*;

import com.toeic.vocabulary.adapters.security.TokenService;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import org.flywaydb.core.Flyway;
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
        "services.internal-key=phase3b-fixture-internal-key",
        "toeic.vocabulary.outbox.enabled=false"
})
class VocabularyLookupDatabaseIT {

    @LocalServerPort private int port;
    @Autowired private TokenService tokens;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();


    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry properties) {
        String url = System.getenv("TOEIC_VOCAB_TEST_DB_URL");
        String user = System.getenv().getOrDefault("TOEIC_VOCAB_TEST_DB_USER", "toeic");
        String password = System.getenv().getOrDefault("TOEIC_VOCAB_TEST_DB_PASSWORD", "toeic_password");
        String schema = "vocab_lookup_" + UUID.randomUUID().toString().replace("-", "");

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


    @Test
    void requiresValidBearerAndLearnerRole() throws Exception {
        assertError(lookup("obligated", null), 401, "UNAUTHORIZED");
        assertError(lookup("obligated", "invalid"), 401, "UNAUTHORIZED");
        assertError(lookup("obligated", token("TEACHER")), 403, "FORBIDDEN");
        assertError(lookup("obligated", token("ADMIN")), 403, "FORBIDDEN");
    }

    @Test
    void returnsExactDtoAndPrivateNoStore() throws Exception {
        var response = lookup("Obligated,", token("LEARNER"));
        assertEquals(200, response.statusCode());
        assertEquals("private, no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        JsonNode result = json.readTree(response.body());
        assertEquals(Set.of("cardId", "deckId", "englishWord", "ipa", "partOfSpeech",
                "vietnameseMeaning", "exampleSentenceEn", "exampleSentenceVi", "toeicTip", "saved"),
                Set.copyOf(result.propertyNames()));
        var expected = jdbc.queryForMap("SELECT * FROM flashcards WHERE lower(english_word) = 'obligated'");
        assertEquals(expected.get("card_id").toString(), result.get("cardId").asText());
        assertEquals(expected.get("deck_id").toString(), result.get("deckId").asText());
        assertEquals(expected.get("english_word"), result.get("englishWord").asText());
        assertEquals(expected.get("vietnamese_meaning"), result.get("vietnameseMeaning").asText());
        assertTrue(result.get("saved").isBoolean());
        assertFalse(result.get("saved").asBoolean());
    }

    @Test
    void normalizesCaseAndTypographicPunctuation() throws Exception {
        UUID deckId = addDeck(true, 1);
        addCard(deckId, "Work-ready's", 1);
        var response = lookup("  \u2018WORK\u2011READY\u2019S\u2019  ", token("LEARNER"));
        assertEquals(200, response.statusCode());
        assertEquals("Work-ready's", json.readTree(response.body()).get("englishWord").asText());
    }

    @Test
    void rejectsMissingOversizedAndMalformedInput() throws Exception {
        String learner = token("LEARNER");
        for (String invalid : Arrays.asList(null, "", "...", "obligated" + ".".repeat(112),
                "two words", "caf\u00e9", "word' OR 'a'='a", "word--word", "word+word")) {
            assertError(lookup(invalid, learner), 400, "VALIDATION_FAILED");
        }
        assertEquals(200, lookup("obligated" + ".".repeat(111), learner).statusCode());
    }

    @Test
    void matchesWholeWordAndHidesUnpublishedSources() throws Exception {
        addCard(addDeck(false, 1), "lookuphidden", 1);
        String learner = token("LEARNER");
        for (String word : List.of("obligate", "ligated", "obligateds", "lookuphidden")) {
            assertError(lookup(word, learner), 404, "WORD_NOT_FOUND");
        }
    }

    @Test
    void choosesPublishedCardByDisplayOrderThenDeckIdThenPosition() throws Exception {
        UUID lowerPriority = addDeck(true, 20);
        UUID first = addDeck(true, 10);
        UUID second = addDeck(true, 10);
        UUID expectedDeck = first.toString().compareTo(second.toString()) < 0 ? first : second;
        addCard(lowerPriority, "lookuptie", 1);
        addCard(first, "lookuptie", 3);
        addCard(second, "lookuptie", 3);
        UUID expected = addCard(expectedDeck, "lookuptie", 2);
        addCard(addDeck(false, 1), "lookuptie", 1);

        var response = lookup("lookuptie", token("LEARNER"));
        assertEquals(200, response.statusCode());
        assertEquals(expected.toString(), json.readTree(response.body()).get("cardId").asText());
    }

    private UUID addDeck(boolean published, int order) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO decks (deck_id, slug, title, description, category, cefr_level, published, visibility, display_order) VALUES (?, ?, ?, 'Test deck', ?, 'B1', ?, ?, ?)",
                id, id.toString(), "Lookup test", "OFFICE", published, published ? "PUBLIC" : "PRIVATE", order);
        return id;
    }

    private UUID addCard(UUID deck, String word, int position) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO flashcards (card_id, deck_id, english_word, ipa, part_of_speech, vietnamese_meaning, example_sentence_en, example_sentence_vi, position) VALUES (?, ?, ?, 'ipa', 'noun', ?, 'Example', 'Example', ?)",
                id, deck, word, "Test meaning", position);
        return id;
    }

    private String token(String role) {
        return tokens.issue(UUID.randomUUID(), role);
    }

    private HttpResponse<String> lookup(String word, String token) throws Exception {
        String query = word == null ? "" : "?word=" + URLEncoder.encode(word, StandardCharsets.UTF_8);
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ms/v1/vocabulary/lookup" + query))
                .timeout(Duration.ofSeconds(10));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertError(HttpResponse<String> response, int status, String code) {
        assertEquals(status, response.statusCode(), response.body());
        JsonNode error = json.readTree(response.body());
        assertEquals(Set.of("code", "message", "details"), Set.copyOf(error.propertyNames()));
        assertEquals(code, error.get("code").asText());
        assertTrue(error.get("message").isString());
        assertTrue(error.get("details").isNull());
    }
}