package com.toeic.vocabulary.entrypoints;

import static org.junit.jupiter.api.Assertions.*;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "auth.jwt-secret=vocabulary-admin-moderation-fixture-secret-only",
        "services.internal-key=vocabulary-admin-fixture-internal-key",
        "toeic.vocabulary.outbox.enabled=false"
})
class VocabularyAdminModerationDatabaseIT {

    private static final String JWT_SECRET = "vocabulary-admin-moderation-fixture-secret-only";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static String jdbcUrl;
    private static String dbUser;
    private static String dbPassword;

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry properties) {
        String url = System.getenv("TOEIC_VOCAB_TEST_DB_URL");
        assertNotNull(url, "PostgreSQL fixture URL is required");
        String schema = "vocab_admin_" + UUID.randomUUID().toString().replace("-", "");
        jdbcUrl = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        dbUser = System.getenv("TOEIC_VOCAB_TEST_DB_USER");
        dbPassword = System.getenv("TOEIC_VOCAB_TEST_DB_PASSWORD");
        try (Connection conn = DriverManager.getConnection(url, dbUser, dbPassword);
             Statement st = conn.createStatement()) {
            st.execute("CREATE SCHEMA IF NOT EXISTS " + schema);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        properties.add("spring.datasource.url", () -> jdbcUrl);
        properties.add("spring.datasource.username", () -> dbUser);
        properties.add("spring.datasource.password", () -> dbPassword);
        properties.add("spring.flyway.schemas", () -> schema);
    }

    @Test
    void nonAdminForbiddenOnAllAdminEndpoints() throws Exception {
        UUID deckId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        for (String role : List.of("LEARNER", "TEACHER")) {
            String token = token(UUID.randomUUID(), role);
            assertEquals(403, get("/admin/decks", token).statusCode());
            assertEquals(403, get("/admin/decks/" + deckId, token).statusCode());
            assertEquals(403, post("/admin/decks/" + deckId + "/remove", token, "0",
                    Map.of("reasonCode", "SPAM", "note", "spam")).statusCode());
            assertEquals(403, post("/admin/decks/" + deckId + "/restore", token, "0",
                    Map.of("restoreAs", "PUBLIC")).statusCode());
            assertEquals(403, get("/admin/decks/" + deckId + "/audit", token).statusCode());
            assertEquals(403, get("/admin/usage?userId=" + userId, token).statusCode());
        }
    }

    @Test
    void adminCannotReadOrModerateOtherUsersPrivateDecks() throws Exception {
        UUID teacherId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        String teacherToken = token(teacherId, "TEACHER");
        String adminToken = token(adminId, "ADMIN");

        JsonNode created = createDeck(teacherToken, "Private Teacher Deck", false);
        UUID privateDeckId = UUID.fromString(created.get("deckId").asText());

        HttpResponse<String> listRes = get("/admin/decks?scope=PUBLIC&size=100", adminToken);
        assertEquals(200, listRes.statusCode());
        for (JsonNode item : JSON.readTree(listRes.body()).get("items")) {
            assertNotEquals(privateDeckId.toString(), item.get("deckId").asText());
        }

        assertEquals(404, get("/admin/decks/" + privateDeckId, adminToken).statusCode());
        assertEquals(404, post("/admin/decks/" + privateDeckId + "/remove", adminToken, "0",
                Map.of("reasonCode", "SPAM", "note", "test")).statusCode());
        assertEquals(404, post("/admin/decks/" + privateDeckId + "/restore", adminToken, "0",
                Map.of("restoreAs", "PUBLIC")).statusCode());
        assertEquals(404, get("/admin/decks/" + privateDeckId + "/audit", adminToken).statusCode());
    }

    @Test
    void adminListSupportsScopeStatusSearchAndPagination() throws Exception {
        UUID adminId = UUID.randomUUID();
        String adminToken = token(adminId, "ADMIN");

        JsonNode sysDeck = createDeck(adminToken, "System Moderation Deck", true);
        String sysId = sysDeck.get("deckId").asText();

        HttpResponse<String> sysList = get("/admin/decks?scope=SYSTEM&q=Moderation&page=0&size=10", adminToken);
        assertEquals(200, sysList.statusCode());
        JsonNode sysBody = JSON.readTree(sysList.body());
        assertTrue(sysBody.get("items").size() >= 1);
        assertEquals("SYSTEM", sysBody.get("items").get(0).get("ownerType").asText());

        assertEquals(400, get("/admin/decks?size=101", adminToken).statusCode());

        // Large page values must not overflow int and cause 500
        HttpResponse<String> hugePage1 = get("/admin/decks?page=21474837&size=100", adminToken);
        assertEquals(200, hugePage1.statusCode());
        assertEquals(0, JSON.readTree(hugePage1.body()).get("items").size());

        HttpResponse<String> hugePage2 = get("/admin/decks?page=2147483647&size=100", adminToken);
        assertEquals(200, hugePage2.statusCode());
        assertEquals(0, JSON.readTree(hugePage2.body()).get("items").size());

        // LIKE wildcards in q must be escaped
        HttpResponse<String> pctSearch = get("/admin/decks?scope=SYSTEM&q=%25", adminToken);
        assertEquals(200, pctSearch.statusCode());
        assertEquals(0, JSON.readTree(pctSearch.body()).get("items").size());

        HttpResponse<String> underSearch = get("/admin/decks?scope=SYSTEM&q=_", adminToken);
        assertEquals(200, underSearch.statusCode());
        assertEquals(0, JSON.readTree(underSearch.body()).get("items").size());
    }

    @Test
    void removeDeckHidesImmediatelyAndPreservesProgressAndHistory() throws Exception {
        UUID teacherId = UUID.randomUUID();
        UUID learnerId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        String teacherToken = token(teacherId, "TEACHER");
        String learnerToken = token(learnerId, "LEARNER");
        String adminToken = token(adminId, "ADMIN");

        JsonNode deck = createDeck(teacherToken, "Moderation Target Deck", false);
        UUID deckId = UUID.fromString(deck.get("deckId").asText());
        JsonNode card = addCard(teacherToken, deckId, "ubiquitous");
        UUID cardId = UUID.fromString(card.get("cardId").asText());
        long version = publishDeck(teacherToken, deckId, deck.get("version").asLong());

        // Learner studies and saves card
        HttpResponse<String> reviewRes = post("/reviews", learnerToken, null, Map.of(
                "requestId", UUID.randomUUID().toString(),
                "cardId", cardId.toString(),
                "rating", "GOOD",
                "expectedVersion", 0
        ));
        assertEquals(200, reviewRes.statusCode());
        HttpResponse<String> saveRes = post("/saved-cards", learnerToken, null, Map.of("cardId", cardId.toString()));
        assertTrue(saveRes.statusCode() == 200 || saveRes.statusCode() == 201);

        int progressBefore = countRows("learner_card_progress", learnerId);
        int logsBefore = countRows("review_logs", learnerId);
        assertEquals(1, progressBefore);
        assertEquals(1, logsBefore);

        // Missing reasonCode/note -> 400
        assertEquals(400, post("/admin/decks/" + deckId + "/remove", adminToken, String.valueOf(version),
                Map.of("reasonCode", "SPAM", "note", "")).statusCode());

        // Admin removes deck
        HttpResponse<String> removeRes = post("/admin/decks/" + deckId + "/remove", adminToken, String.valueOf(version),
                Map.of("reasonCode", "SPAM", "note", "Violates policy"));
        assertEquals(200, removeRes.statusCode());
        JsonNode removedBody = JSON.readTree(removeRes.body());
        assertEquals("REMOVED", removedBody.get("status").asText());
        assertNull(removedBody.get("owner").get("ownerDisplayName").asText(null));

        // Immediately hidden from public library, lookup, saved-cards
        assertFalse(get("/decks", learnerToken).body().contains(deckId.toString()));
        assertFalse(get("/lookup?word=ubiquitous", learnerToken).body().contains(cardId.toString()));

        // Learner with progress cannot review (409 DECK_UNAVAILABLE)
        HttpResponse<String> blockedReview = post("/reviews", learnerToken, null, Map.of(
                "requestId", UUID.randomUUID().toString(),
                "cardId", cardId.toString(),
                "rating", "GOOD",
                "expectedVersion", 1
        ));
        assertEquals(409, blockedReview.statusCode());
        assertEquals("DECK_UNAVAILABLE", JSON.readTree(blockedReview.body()).get("code").asText());

        // Owner sees removedReasonCode
        HttpResponse<String> ownerDetail = get("/decks/" + deckId, teacherToken);
        assertEquals(200, ownerDetail.statusCode());
        assertEquals("SPAM", JSON.readTree(ownerDetail.body()).get("deck").get("removedReasonCode").asText());

        // Learner with progress sees REMOVED status without card content
        HttpResponse<String> learnerDetail = get("/decks/" + deckId, learnerToken);
        assertEquals(200, learnerDetail.statusCode());
        JsonNode learnerDetailJson = JSON.readTree(learnerDetail.body());
        assertEquals("REMOVED", learnerDetailJson.get("deck").get("status").asText());
        assertEquals(0, learnerDetailJson.get("cards").size());

        // Progress and review_logs preserved
        assertEquals(progressBefore, countRows("learner_card_progress", learnerId));
        assertEquals(logsBefore, countRows("review_logs", learnerId));
    }

    @Test
    void restoreDeckValidatesRestoreAsAndAuditOrderAndUsage() throws Exception {
        UUID teacherId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        String teacherToken = token(teacherId, "TEACHER");
        String adminToken = token(adminId, "ADMIN");

        JsonNode deck = createDeck(teacherToken, "Restore Flow Deck", false);
        UUID deckId = UUID.fromString(deck.get("deckId").asText());
        addCard(teacherToken, deckId, "resilient");
        long version = publishDeck(teacherToken, deckId, deck.get("version").asLong());

        HttpResponse<String> rem = post("/admin/decks/" + deckId + "/remove", adminToken, String.valueOf(version),
                Map.of("reasonCode", "INACCURATE", "note", "Needs fix"));
        assertEquals(200, rem.statusCode());
        long removedVersion = JSON.readTree(rem.body()).get("version").asLong();

        // Owner cannot self-restore REMOVED deck
        assertEquals(409, post("/decks/" + deckId + "/restore", teacherToken, String.valueOf(removedVersion), Map.of()).statusCode());

        // Missing restoreAs -> 400 RESTORE_AS_REQUIRED
        HttpResponse<String> missingRestoreAs = post("/admin/decks/" + deckId + "/restore", adminToken,
                String.valueOf(removedVersion), Map.of("note", "ok"));
        assertEquals(400, missingRestoreAs.statusCode());
        assertEquals("RESTORE_AS_REQUIRED", JSON.readTree(missingRestoreAs.body()).get("code").asText());

        // Restore as PRIVATE -> returned to owner, not in public library, and admin can no longer read PRIVATE
        HttpResponse<String> restoredPrivate = post("/admin/decks/" + deckId + "/restore", adminToken,
                String.valueOf(removedVersion), Map.of("restoreAs", "PRIVATE", "note", "Fix privately"));
        assertEquals(200, restoredPrivate.statusCode());
        JsonNode restoredJson = JSON.readTree(restoredPrivate.body());
        assertEquals("ACTIVE", restoredJson.get("status").asText());
        assertEquals("PRIVATE", restoredJson.get("visibility").asText());
        assertFalse(get("/decks?scope=PUBLIC", teacherToken).body().contains(deckId.toString()));
        assertEquals(404, get("/admin/decks/" + deckId + "/audit", adminToken).statusCode());

        // Publish again, remove, and restore as PUBLIC -> audit has ADMIN_RESTORE then ADMIN_REMOVE
        long privVer = restoredJson.get("version").asLong();
        long pubVer2 = publishDeck(teacherToken, deckId, privVer);
        HttpResponse<String> rem2 = post("/admin/decks/" + deckId + "/remove", adminToken, String.valueOf(pubVer2),
                Map.of("reasonCode", "SPAM", "note", "Second remove"));
        long rem2Ver = JSON.readTree(rem2.body()).get("version").asLong();
        assertEquals(200, post("/admin/decks/" + deckId + "/restore", adminToken, String.valueOf(rem2Ver),
                Map.of("restoreAs", "PUBLIC", "note", "Restored public")).statusCode());

        HttpResponse<String> auditRes = get("/admin/decks/" + deckId + "/audit", adminToken);
        assertEquals(200, auditRes.statusCode());
        JsonNode audit = JSON.readTree(auditRes.body());
        assertTrue(audit.size() >= 2);
        assertEquals("ADMIN_RESTORE", audit.get(0).get("action").asText());
        assertEquals("ADMIN_REMOVE", audit.get(1).get("action").asText());

        // Usage endpoint: returns counts only, no deck titles
        HttpResponse<String> usageRes = get("/admin/usage?userId=" + teacherId, adminToken);
        assertEquals(200, usageRes.statusCode());
        assertFalse(usageRes.body().contains("Restore Flow Deck"));
        JsonNode usage = JSON.readTree(usageRes.body());
        assertTrue(usage.get("activeDecks").asLong() >= 1);
        assertTrue(usage.get("totalCards").asLong() >= 1);

        // System deck can only be restored as PUBLIC
        JsonNode sysDeck = createDeck(adminToken, "System Restore Deck", true);
        UUID sysId = UUID.fromString(sysDeck.get("deckId").asText());
        addCard(adminToken, sysId, "systemic");
        long sysVer = publishDeck(adminToken, sysId, sysDeck.get("version").asLong());
        HttpResponse<String> sysRem = post("/admin/decks/" + sysId + "/remove", adminToken, String.valueOf(sysVer),
                Map.of("reasonCode", "OTHER", "note", "temp"));
        long sysRemVer = JSON.readTree(sysRem.body()).get("version").asLong();
        assertEquals(409, post("/admin/decks/" + sysId + "/restore", adminToken, String.valueOf(sysRemVer),
                Map.of("restoreAs", "PRIVATE")).statusCode());
        assertEquals(200, post("/admin/decks/" + sysId + "/restore", adminToken, String.valueOf(sysRemVer),
                Map.of("restoreAs", "PUBLIC")).statusCode());
    }

    @Test
    void concurrentAdminRemoveWithSameIfMatchAllowsOnlyOne() throws Exception {
        UUID teacherId = UUID.randomUUID();
        String teacherToken = token(teacherId, "TEACHER");
        String admin1 = token(UUID.randomUUID(), "ADMIN");
        String admin2 = token(UUID.randomUUID(), "ADMIN");

        JsonNode deck = createDeck(teacherToken, "Concurrent Remove Deck", false);
        UUID deckId = UUID.fromString(deck.get("deckId").asText());
        addCard(teacherToken, deckId, "concurrent");
        long version = publishDeck(teacherToken, deckId, deck.get("version").asLong());

        // Stale If-Match must return 409 STALE_VERSION
        HttpResponse<String> staleRes = post("/admin/decks/" + deckId + "/remove", admin1, String.valueOf(version + 99),
                Map.of("reasonCode", "SPAM", "note", "stale"));
        assertEquals(409, staleRes.statusCode());
        assertEquals("STALE_VERSION", JSON.readTree(staleRes.body()).get("code").asText());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> task1 = () -> {
                ready.countDown();
                start.await();
                return post("/admin/decks/" + deckId + "/remove", admin1, String.valueOf(version),
                        Map.of("reasonCode", "SPAM", "note", "admin1")).statusCode();
            };
            Callable<Integer> task2 = () -> {
                ready.countDown();
                start.await();
                return post("/admin/decks/" + deckId + "/remove", admin2, String.valueOf(version),
                        Map.of("reasonCode", "SPAM", "note", "admin2")).statusCode();
            };
            Future<Integer> f1 = pool.submit(task1);
            Future<Integer> f2 = pool.submit(task2);
            ready.await();
            start.countDown();
            List<Integer> codes = List.of(f1.get(), f2.get());
            assertEquals(1, codes.stream().filter(c -> c == 200).count());
            assertEquals(1, codes.stream().filter(c -> c == 409).count());
        } finally {
            pool.shutdownNow();
        }
    }

    private JsonNode createDeck(String token, String title, boolean system) throws Exception {
        HttpResponse<String> res = post("/decks", token, null, Map.of(
                "title", title, "description", "Desc", "category", "OTHER", "cefrLevel", "B2", "system", system));
        assertEquals(201, res.statusCode());
        return JSON.readTree(res.body()).get("deck");
    }

    private JsonNode addCard(String token, UUID deckId, String word) throws Exception {
        HttpResponse<String> res = post("/decks/" + deckId + "/cards", token, null, Map.of(
                "englishWord", word, "ipa", "/test/", "partOfSpeech", "noun",
                "vietnameseMeaning", "nghia", "exampleSentenceEn", "Example.", "exampleSentenceVi", "Vi du."));
        assertEquals(201, res.statusCode());
        return JSON.readTree(res.body());
    }

    private long publishDeck(String token, UUID deckId, long version) throws Exception {
        HttpResponse<String> res = post("/decks/" + deckId + "/publish", token, String.valueOf(version), Map.of(
                "license", "PROJECT_OWNED", "authorAttribution", "Author", "rightsConfirmed", true));
        assertEquals(200, res.statusCode());
        return JSON.readTree(res.body()).get("deck").get("version").asLong();
    }

    private int countRows(String table, UUID learnerId) throws Exception {
        try (Connection conn = DriverManager.getConnection(jdbcUrl, dbUser, dbPassword);
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM " + table + " WHERE learner_id = ?")) {
            ps.setObject(1, learnerId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ms/v1/vocabulary" + path))
                .header("Authorization", "Bearer " + token)
                .GET().build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String token, String ifMatch, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ms/v1/vocabulary" + path))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json");
        if (ifMatch != null) {
            b.header("If-Match", ifMatch);
        }
        b.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String token(UUID userId, String role) throws Exception {
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        long now = Instant.now().getEpochSecond();
        String payloadJson = JSON.writeValueAsString(Map.of(
                "iss", "toeic-identity",
                "aud", "toeic-services",
                "sub", userId.toString(),
                "roles", List.of(role),
                "iat", now,
                "exp", now + 3600
        ));
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String signingInput = header + "." + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(JWT_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        return signingInput + "." + sig;
    }
}
