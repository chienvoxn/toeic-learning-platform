package com.toeic.vocabulary.entrypoints;

import static org.junit.jupiter.api.Assertions.*;

import com.toeic.vocabulary.adapters.security.TokenService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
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
        "auth.jwt-secret=vocabulary-copy-csv-fixture-secret-only",
        "services.internal-key=vocabulary-copy-csv-internal-key",
        "toeic.vocabulary.outbox.enabled=false"
})
class VocabularyCopyAndCsvDatabaseIT {
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TokenService tokens;
    @Autowired private ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry properties) {
        String url = System.getenv("TOEIC_VOCAB_TEST_DB_URL");
        assertNotNull(url, "PostgreSQL fixture URL is required");
        String schema = "vocab_copy_csv_" + UUID.randomUUID().toString().replace("-", "");
        properties.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema);
        properties.add("spring.datasource.username", () -> System.getenv("TOEIC_VOCAB_TEST_DB_USER"));
        properties.add("spring.datasource.password", () -> System.getenv("TOEIC_VOCAB_TEST_DB_PASSWORD"));
    }

    @Test
    void learnerPrivateDeckHiddenFromOthersAndCopyCreatesPrivateDeckWithSourceMetadata() throws Exception {
        UUID teacherId = UUID.randomUUID();
        UUID learnerId = UUID.randomUUID();
        String teacherToken = token(teacherId, "TEACHER");
        String learnerToken = token(learnerId, "LEARNER");

        // V3-1: Learner creates private deck, hidden from Teacher's GET /decks
        HttpResponse<String> learnerDeckRes = postJson("/ms/v1/vocabulary/decks", learnerToken,
                "{\"title\":\"Learner Secret\",\"description\":\"Private\",\"category\":\"OTHER\",\"cefrLevel\":\"B1\"}");
        assertEquals(201, learnerDeckRes.statusCode());
        String learnerDeckId = json.readTree(learnerDeckRes.body()).get("deck").get("deckId").asText();

        HttpResponse<String> teacherList = get("/ms/v1/vocabulary/decks?scope=ALL", teacherToken);
        assertEquals(200, teacherList.statusCode());
        assertFalse(teacherList.body().contains(learnerDeckId));

        // Teacher cannot copy Learner's private deck -> 404
        assertEquals(404, postJson("/ms/v1/vocabulary/decks/" + learnerDeckId + "/copy", teacherToken, "{}").statusCode());

        // Teacher creates & publishes a public deck with 2 cards (1 soft-deleted)
        HttpResponse<String> pubDeckRes = postJson("/ms/v1/vocabulary/decks", teacherToken,
                "{\"title\":\"Public Source\",\"description\":\"Desc\",\"category\":\"BUSINESS\",\"cefrLevel\":\"B2\"}");
        assertEquals(201, pubDeckRes.statusCode());
        String sourceDeckId = json.readTree(pubDeckRes.body()).get("deck").get("deckId").asText();
        String v1 = pubDeckRes.headers().firstValue("ETag").orElseThrow();

        HttpResponse<String> c1 = postJson("/ms/v1/vocabulary/decks/" + sourceDeckId + "/cards", teacherToken,
                "{\"englishWord\":\"negotiate\",\"ipa\":\"/nɪˈɡəʊʃieɪt/\",\"partOfSpeech\":\"verb\",\"vietnameseMeaning\":\"đàm phán\",\"exampleSentenceEn\":\"We negotiate terms.\",\"exampleSentenceVi\":\"Chúng tôi đàm phán điều khoản.\",\"toeicTip\":\"Part 5\"}");
        assertEquals(201, c1.statusCode());
        String card1Id = json.readTree(c1.body()).get("cardId").asText();

        HttpResponse<String> c2 = postJson("/ms/v1/vocabulary/decks/" + sourceDeckId + "/cards", teacherToken,
                "{\"englishWord\":\"deleted\",\"ipa\":\"/dɪˈliːtɪd/\",\"partOfSpeech\":\"adj\",\"vietnameseMeaning\":\"đã xóa\",\"exampleSentenceEn\":\"Deleted word.\",\"exampleSentenceVi\":\"Từ đã xóa.\"}");
        assertEquals(201, c2.statusCode());
        String card2Id = json.readTree(c2.body()).get("cardId").asText();
        assertEquals(204, delete("/ms/v1/vocabulary/decks/" + sourceDeckId + "/cards/" + card2Id, teacherToken).statusCode());

        HttpResponse<String> pubRes = postJsonWithIfMatch("/ms/v1/vocabulary/decks/" + sourceDeckId + "/publish", teacherToken, v1,
                "{\"license\":\"CC_BY\",\"authorAttribution\":\"Teacher A\",\"rightsConfirmed\":true}");
        assertEquals(200, pubRes.statusCode());

        // V3-2: Learner copies public deck
        HttpResponse<String> copyRes = postJson("/ms/v1/vocabulary/decks/" + sourceDeckId + "/copy", learnerToken,
                "{\"title\":\"My Copied Deck\"}");
        assertEquals(201, copyRes.statusCode());
        JsonNode copyJson = json.readTree(copyRes.body());
        String copiedDeckId = copyJson.get("deck").get("deckId").asText();
        assertEquals("PRIVATE", copyJson.get("deck").get("visibility").asText());
        assertEquals("ACTIVE", copyJson.get("deck").get("status").asText());
        assertEquals(1, copyJson.get("cards").size());
        String copiedCardId = copyJson.get("cards").get(0).get("cardId").asText();
        assertNotEquals(card1Id, copiedCardId);

        // Verify DB metadata & slug & no progress copied
        String slug = jdbc.queryForObject("SELECT slug FROM decks WHERE deck_id = ?", String.class, UUID.fromString(copiedDeckId));
        assertTrue(slug.startsWith("u-") && slug.length() == 12);
        assertEquals(UUID.fromString(sourceDeckId), jdbc.queryForObject("SELECT copied_from_deck_id FROM decks WHERE deck_id = ?", UUID.class, UUID.fromString(copiedDeckId)));
        assertEquals(teacherId, jdbc.queryForObject("SELECT source_owner_id FROM decks WHERE deck_id = ?", UUID.class, UUID.fromString(copiedDeckId)));
        assertEquals("CC_BY", jdbc.queryForObject("SELECT source_license FROM decks WHERE deck_id = ?", String.class, UUID.fromString(copiedDeckId)));
        assertEquals(UUID.fromString(card1Id), jdbc.queryForObject("SELECT copied_from_card_id FROM flashcards WHERE card_id = ?", UUID.class, UUID.fromString(copiedCardId)));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM learner_card_progress WHERE card_id = ?", Integer.class, UUID.fromString(copiedCardId)));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM review_logs WHERE deck_id = ?", Integer.class, UUID.fromString(copiedDeckId)));

        // Copy-of-copy preserves upstream provenance (sourceOwnerId, sourceLicense, sourceAttribution, sourceRevision)
        HttpResponse<String> copyOfCopyRes = postJson("/ms/v1/vocabulary/decks/" + copiedDeckId + "/copy", learnerToken,
                "{\"title\":\"Copy of Copy\"}");
        assertEquals(201, copyOfCopyRes.statusCode());
        String copyOfCopyId = json.readTree(copyOfCopyRes.body()).get("deck").get("deckId").asText();
        Integer rev1 = jdbc.queryForObject("SELECT source_revision FROM decks WHERE deck_id = ?", Integer.class, UUID.fromString(copiedDeckId));
        assertEquals(teacherId, jdbc.queryForObject("SELECT source_owner_id FROM decks WHERE deck_id = ?", UUID.class, UUID.fromString(copyOfCopyId)));
        assertEquals("CC_BY", jdbc.queryForObject("SELECT source_license FROM decks WHERE deck_id = ?", String.class, UUID.fromString(copyOfCopyId)));
        assertEquals("Teacher A", jdbc.queryForObject("SELECT source_attribution FROM decks WHERE deck_id = ?", String.class, UUID.fromString(copyOfCopyId)));
        assertEquals(rev1, jdbc.queryForObject("SELECT source_revision FROM decks WHERE deck_id = ?", Integer.class, UUID.fromString(copyOfCopyId)));

        // Edit card in source deck -> copy again -> source_revision increases
        assertEquals(200, patchJsonWithIfMatch("/ms/v1/vocabulary/decks/" + sourceDeckId + "/cards/" + card1Id,
                teacherToken, "\"1\"", "{\"toeicTip\":\"Part 5 updated\"}").statusCode());
        HttpResponse<String> copy2Res = postJson("/ms/v1/vocabulary/decks/" + sourceDeckId + "/copy", learnerToken,
                "{\"title\":\"Copy After Edit\"}");
        assertEquals(201, copy2Res.statusCode());
        String copy2Id = json.readTree(copy2Res.body()).get("deck").get("deckId").asText();
        Integer rev2 = jdbc.queryForObject("SELECT source_revision FROM decks WHERE deck_id = ?", Integer.class, UUID.fromString(copy2Id));
        assertTrue(rev2 > rev1, "Expected source_revision after edit (" + rev2 + ") > initial (" + rev1 + ")");

        // Copied deck cannot be published -> 409 COPY_NOT_PUBLISHABLE
        String copyEtag = copyRes.headers().firstValue("ETag").orElseThrow();
        HttpResponse<String> publishCopy = postJsonWithIfMatch("/ms/v1/vocabulary/decks/" + copiedDeckId + "/publish",
                token(learnerId, "TEACHER"), copyEtag,
                "{\"license\":\"CC_BY\",\"authorAttribution\":\"Me\",\"rightsConfirmed\":true}");
        assertEquals(409, publishCopy.statusCode());
        assertEquals("COPY_NOT_PUBLISHABLE", json.readTree(publishCopy.body()).get("code").asText());
    }

    @Test
    void csvExportInjectionProtectionRoundTripAndAtomicValidation() throws Exception {
        UUID teacherId = UUID.randomUUID();
        UUID otherTeacherId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        String teacherToken = token(teacherId, "TEACHER");
        String otherToken = token(otherTeacherId, "TEACHER");
        String adminToken = token(adminId, "ADMIN");

        HttpResponse<String> deckRes = postJson("/ms/v1/vocabulary/decks", teacherToken,
                "{\"title\":\"CSV Deck\",\"description\":\"Desc\",\"category\":\"OFFICE\",\"cefrLevel\":\"B1\"}");
        String deckId = json.readTree(deckRes.body()).get("deck").get("deckId").asText();

        // Add card with formula injection payload + Vietnamese UTF-8
        assertEquals(201, postJson("/ms/v1/vocabulary/decks/" + deckId + "/cards", teacherToken,
                "{\"englishWord\":\"=cmd|'/C calc'!A0\",\"ipa\":\"/tɛst/\",\"partOfSpeech\":\"noun\",\"vietnameseMeaning\":\"kiểm thử, tiếng Việt\",\"exampleSentenceEn\":\"Run =1+1.\",\"exampleSentenceVi\":\"Chạy thử.\"}").statusCode());

        // Export CSV
        HttpResponse<String> exportRes = get("/ms/v1/vocabulary/decks/" + deckId + "/export.csv", teacherToken);
        assertEquals(200, exportRes.statusCode());
        assertTrue(exportRes.headers().firstValue("Content-Disposition").orElse("").contains("attachment"));
        String csvBody = exportRes.body();
        assertTrue(csvBody.contains("'=cmd|'/C calc'!A0"));
        assertTrue(csvBody.contains("\"kiểm thử, tiếng Việt\""));

        // Round-trip into empty private deck
        HttpResponse<String> targetRes = postJson("/ms/v1/vocabulary/decks", teacherToken,
                "{\"title\":\"Import Target\",\"description\":\"Desc\",\"category\":\"OFFICE\",\"cefrLevel\":\"B1\"}");
        String targetDeckId = json.readTree(targetRes.body()).get("deck").get("deckId").asText();

        String version = targetRes.headers().firstValue("ETag").orElseThrow();
        byte[] exportedCsv = csvBody.getBytes(StandardCharsets.UTF_8);
        HttpResponse<String> staleRes = postCsvImport(targetDeckId, teacherToken, exportedCsv, "999");
        assertEquals(409, staleRes.statusCode());
        assertEquals("STALE_VERSION", json.readTree(staleRes.body()).get("code").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM flashcards WHERE deck_id = ?",
                Integer.class, UUID.fromString(targetDeckId)));
        HttpResponse<String> importRes = postCsvImport(targetDeckId, teacherToken, exportedCsv, version);
        assertEquals(200, importRes.statusCode());
        assertEquals(1, json.readTree(importRes.body()).get("created").asInt());

        // Other teacher and Admin cannot import into Teacher's deck -> 404
        assertEquals(404, postCsvImport(targetDeckId, otherToken, csvBody.getBytes(StandardCharsets.UTF_8)).statusCode());
        assertEquals(404, postCsvImport(targetDeckId, adminToken, csvBody.getBytes(StandardCharsets.UTF_8)).statusCode());

        // Atomic validation: 1 valid row + 1 invalid row -> 400 CSV_INVALID, 0 written
        String badCsv = "english_word,ipa,part_of_speech,vietnamese_meaning,example_sentence_en,example_sentence_vi\n"
                + "valid,/v/,noun,hợp lệ,Valid.,Hợp lệ.\n"
                + ",/b/,noun,thiếu từ,Missing.,Thiếu.\n";
        HttpResponse<String> badRes = postCsvImport(targetDeckId, teacherToken, badCsv.getBytes(StandardCharsets.UTF_8));
        assertEquals(400, badRes.statusCode());
        JsonNode errJson = json.readTree(badRes.body());
        assertEquals("CSV_INVALID", errJson.get("code").asText());
        assertEquals(3, errJson.get("details").get(0).get("line").asInt());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM flashcards WHERE deck_id = ? AND deleted_at IS NULL",
                Integer.class, UUID.fromString(targetDeckId)));

        // Boundary > 1000 rows -> 413 CSV_TOO_LARGE
        StringBuilder bigCsv = new StringBuilder("english_word,ipa,part_of_speech,vietnamese_meaning,example_sentence_en,example_sentence_vi\n");
        for (int i = 0; i < 1001; i++) {
            bigCsv.append("w").append(i).append(",/w/,noun,m,e,v\n");
        }
        assertEquals(413, postCsvImport(targetDeckId, teacherToken, bigCsv.toString().getBytes(StandardCharsets.UTF_8)).statusCode());

        // Boundary > 1 MiB -> 413 CSV_TOO_LARGE
        byte[] over1MiB = new byte[1_048_577];
        java.util.Arrays.fill(over1MiB, (byte) 'a');
        HttpResponse<String> over1MiBRes = postCsvImport(targetDeckId, teacherToken, over1MiB);
        assertEquals(413, over1MiBRes.statusCode());
        assertEquals("CSV_TOO_LARGE", json.readTree(over1MiBRes.body()).get("code").asText());

        // Non-multipart content-type -> 415 UNSUPPORTED_MEDIA_TYPE
        assertEquals(415, postJson("/ms/v1/vocabulary/decks/" + targetDeckId + "/import", teacherToken, "{}").statusCode());

        // Round-trip '-ing' strips apostrophe prefix on import
        String ingCsv = "english_word,ipa,part_of_speech,vietnamese_meaning,example_sentence_en,example_sentence_vi\n"
                + "'-ing,/ɪŋ/,suffix,hậu tố,Walking.,Đang đi.\n";
        assertEquals(200, postCsvImport(targetDeckId, teacherToken, ingCsv.getBytes(StandardCharsets.UTF_8)).statusCode());
        assertEquals("-ing", jdbc.queryForObject(
                "SELECT english_word FROM flashcards WHERE deck_id = ? AND deleted_at IS NULL ORDER BY position DESC LIMIT 1",
                String.class, UUID.fromString(targetDeckId)));

        // XSS '<' '>' rejected -> 400 CSV_INVALID
        String xssCsv = "english_word,ipa,part_of_speech,vietnamese_meaning,example_sentence_en,example_sentence_vi\n"
                + "<img src=x onerror=alert(1)>,/x/,noun,xss,ex,vi\n";
        assertEquals(400, postCsvImport(targetDeckId, teacherToken, xssCsv.getBytes(StandardCharsets.UTF_8)).statusCode());
    }

    @Test
    void concurrentCopiesAtQuotaBoundaryEnforceLimitAtomically() throws Exception {
        UUID teacherId = UUID.randomUUID();
        UUID learnerId = UUID.randomUUID();
        String teacherToken = token(teacherId, "TEACHER");
        String learnerToken = token(learnerId, "LEARNER");

        HttpResponse<String> pubDeckRes = postJson("/ms/v1/vocabulary/decks", teacherToken,
                "{\"title\":\"Source\",\"description\":\"Desc\",\"category\":\"OTHER\",\"cefrLevel\":\"A1\"}");
        String sourceDeckId = json.readTree(pubDeckRes.body()).get("deck").get("deckId").asText();
        String etag = pubDeckRes.headers().firstValue("ETag").orElseThrow();
        assertEquals(201, postJson("/ms/v1/vocabulary/decks/" + sourceDeckId + "/cards", teacherToken,
                "{\"englishWord\":\"hello\",\"ipa\":\"/həˈloʊ/\",\"partOfSpeech\":\"interj\",\"vietnameseMeaning\":\"xin chào\",\"exampleSentenceEn\":\"Hello!\",\"exampleSentenceVi\":\"Xin chào!\"}").statusCode());
        assertEquals(200, postJsonWithIfMatch("/ms/v1/vocabulary/decks/" + sourceDeckId + "/publish", teacherToken, etag,
                "{\"license\":\"CC0\",\"authorAttribution\":\"Teacher\",\"rightsConfirmed\":true}").statusCode());

        // Pre-fill 49 decks for learner (limit is 50)
        for (int i = 0; i < 49; i++) {
            UUID dId = UUID.randomUUID();
            jdbc.update("INSERT INTO decks (deck_id, slug, title, description, category, cefr_level, published, display_order, created_at, owner_id, visibility, status) VALUES (?, ?, ?, 'd', 'OTHER', 'A1', false, 1, now(), ?, 'PRIVATE', 'ACTIVE')",
                    dId, "u-prefill-" + i, "Deck " + i, learnerId);
        }

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                tasks.add(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return postJson("/ms/v1/vocabulary/decks/" + sourceDeckId + "/copy", learnerToken, "{}").statusCode();
                });
            }
            var f1 = pool.submit(tasks.get(0));
            var f2 = pool.submit(tasks.get(1));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<Integer> codes = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            assertTrue(codes.contains(201) && codes.contains(409), "Expected one 201 and one 409, got: " + codes);
            assertEquals(50, jdbc.queryForObject("SELECT COUNT(*) FROM decks WHERE owner_id = ? AND status <> 'DELETED'", Integer.class, learnerId));
        } finally {
            pool.shutdownNow();
        }
    }

    private String token(UUID userId, String role) {
        return tokens.issue(userId, role);
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String path, String token, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJsonWithIfMatch(String path, String token, String ifMatch, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token)
                .header("If-Match", ifMatch)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> patchJsonWithIfMatch(String path, String token, String ifMatch, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token)
                .header("If-Match", ifMatch)
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String path, String token) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token).DELETE().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postCsvImport(String deckId, String token, byte[] csvBytes) throws Exception {
        return postCsvImport(deckId, token, csvBytes, null);
    }

    private HttpResponse<String> postCsvImport(String deckId, String token, byte[] csvBytes, String version) throws Exception {
        String boundary = "----ToeicCsvBoundary" + UUID.randomUUID();
        byte[] prefix = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"cards.csv\"\r\nContent-Type: text/csv\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] suffix = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[prefix.length + csvBytes.length + suffix.length];
        System.arraycopy(prefix, 0, body, 0, prefix.length);
        System.arraycopy(csvBytes, 0, body, prefix.length, csvBytes.length);
        System.arraycopy(suffix, 0, body, prefix.length + csvBytes.length, suffix.length);

        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/ms/v1/vocabulary/decks/" + deckId + "/import?mode=APPEND"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (version != null) request.header("If-Match", version);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
