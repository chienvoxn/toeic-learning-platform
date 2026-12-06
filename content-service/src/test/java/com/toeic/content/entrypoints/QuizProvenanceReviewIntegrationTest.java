package com.toeic.content.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.data.persistence.ContentProvenance;
import com.toeic.content.data.persistence.ContentProvenanceRepository;
import com.toeic.content.data.persistence.ContentSource;
import com.toeic.content.data.persistence.ContentSourceRepository;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "auth.jwt-secret=prov-review-test-jwt-secret-at-least-32-chars",
        "services.internal-key=prov-review-test-internal-key",
        "import.exam.enabled=false",
        "listening.enabled=false"
})
@Import(QuizProvenanceReviewIntegrationTest.SqlCounterConfig.class)
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class QuizProvenanceReviewIntegrationTest {

    private static final String ROOT = "/ms/v1/contents/quizzes";
    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);
    private static final String LICENSE_SHA = "c".repeat(64);
    private static final OffsetDateTime APPROVED_AT = OffsetDateTime.parse("2026-12-01T00:00:00Z");

    private static String testSchema;
    private static JdbcTemplate rootJdbc;

    @TempDir
    static Path tempDir;

    @TestConfiguration
    static class SqlCounterConfig {
        static final AtomicInteger SQL_COUNT = new AtomicInteger();

        @Bean
        BeanPostProcessor dataSourceSqlCounter() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (bean instanceof DataSource ds && !Proxy.isProxyClass(ds.getClass())) {
                        return Proxy.newProxyInstance(
                                ds.getClass().getClassLoader(),
                                new Class<?>[]{DataSource.class},
                                (proxy, method, args) -> {
                                    Object res = method.invoke(ds, args);
                                    if ("getConnection".equals(method.getName()) && res instanceof Connection conn) {
                                        return wrapConnection(conn);
                                    }
                                    return res;
                                });
                    }
                    return bean;
                }
            };
        }

        private static Connection wrapConnection(Connection conn) {
            return (Connection) Proxy.newProxyInstance(
                    conn.getClass().getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        if ("prepareStatement".equals(method.getName()) || "createStatement".equals(method.getName())) {
                            SQL_COUNT.incrementAndGet();
                        }
                        return method.invoke(conn, args);
                    });
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    TokenService tokens;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ContentSourceRepository contentSources;

    @Autowired
    ContentProvenanceRepository contentProvenance;

    private final HttpClient http = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry properties) {
        String url = System.getenv("DB_URL");
        String user = System.getenv().getOrDefault("DB_USER", "t1");
        String password = System.getenv().getOrDefault("DB_PASSWORD", "");
        String schema = "prov_review_" + UUID.randomUUID().toString().replace("-", "");
        testSchema = schema;
        rootJdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();
        properties.add("spring.datasource.url", () -> url + "?currentSchema=" + schema);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> password);
        properties.add("spring.flyway.schemas", () -> schema);
        properties.add("spring.jpa.properties.hibernate.default_schema", () -> schema);
    }

    @AfterAll
    static void cleanupSchema() {
        if (rootJdbc != null && testSchema != null) {
            rootJdbc.execute("DROP SCHEMA IF EXISTS " + testSchema + " CASCADE");
        }
    }

    // §7.1.1 P0-1
    @Test
    void p0_1_adminVisibilityCannotBypassProvenanceReviewOnPublishableDraft() throws Exception {
        UUID teacherId = UUID.randomUUID();
        String teacher = tokens.issue(teacherId, "TEACHER");
        String admin = tokens.issue(UUID.randomUUID(), "ADMIN");

        UUID quizId = createPublishableDraft(teacher, "Publishable Imported Draft");
        String sourceId = insertValidSource("src-p0-1-" + UUID.randomUUID(), "1", "REQUIRED");
        insertQuizProvenance(quizId, sourceId, HASH_A, null, null);

        HttpResponse<String> adminResp = postJson("/admin/" + quizId + "/visibility", admin,
                Map.of("version", 0, "published", true));
        assertThat(adminResp.statusCode()).isEqualTo(409);
        assertThat(json.readTree(adminResp.body()).get("code").asText()).isEqualTo("PROVENANCE_REVIEW_REQUIRED");

        assertThat(jdbc.queryForObject("SELECT published FROM toeic_quizzes WHERE quiz_id = ?", Boolean.class, quizId))
                .isFalse();

        HttpResponse<String> ownerResp = postJson("/" + quizId + "/publish", teacher, Map.of("version", 0));
        assertThat(ownerResp.statusCode()).isEqualTo(409);
        assertThat(json.readTree(ownerResp.body()).get("code").asText()).isEqualTo("PROVENANCE_REVIEW_REQUIRED");
    }

    // §7.1.2 P0-2
    @Test
    void p0_2_adminVisibilityReturns400BeforeProvenanceWhenDraftNotPublishable() throws Exception {
        UUID teacherId = UUID.randomUUID();
        String teacher = tokens.issue(teacherId, "TEACHER");
        String admin = tokens.issue(UUID.randomUUID(), "ADMIN");

        UUID quizId = createIncompleteDraft(teacher, "Incomplete Imported Draft");
        String sourceId = insertValidSource("src-p0-2-" + UUID.randomUUID(), "1", "REQUIRED");
        insertQuizProvenance(quizId, sourceId, HASH_A, null, null);

        HttpResponse<String> adminResp = postJson("/admin/" + quizId + "/visibility", admin,
                Map.of("version", 0, "published", true));
        assertThat(adminResp.statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT published FROM toeic_quizzes WHERE quiz_id = ?", Boolean.class, quizId))
                .isFalse();
    }

    // §7.1.3 & §7.1.13
    @Test
    void adminUnpublishRestoreAndVersionConflictAndPublishedLimitation() throws Exception {
        String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
        String admin = tokens.issue(UUID.randomUUID(), "ADMIN");

        // Reviewed valid quiz: unpublish -> restore -> version conflict
        UUID quizId = createPublishableDraft(teacher, "Reviewed Quiz");
        String sourceId = insertValidSource("src-adm-" + UUID.randomUUID(), "1", "REQUIRED");
        insertQuizProvenance(quizId, sourceId, HASH_A, UUID.randomUUID(), APPROVED_AT);

        assertThat(postJson("/" + quizId + "/publish", teacher, Map.of("version", 0)).statusCode()).isEqualTo(200);

        HttpResponse<String> unpublish = postJson("/admin/" + quizId + "/visibility", admin,
                Map.of("version", 1, "published", false));
        assertThat(unpublish.statusCode()).isEqualTo(200);
        assertThat(json.readTree(unpublish.body()).get("status").asText()).isEqualTo("DRAFT");
        assertThat(json.readTree(unpublish.body()).get("version").asLong()).isEqualTo(2L);

        HttpResponse<String> wrongVer = postJson("/admin/" + quizId + "/visibility", admin,
                Map.of("version", 1, "published", true));
        assertThat(wrongVer.statusCode()).isEqualTo(409);
        assertThat(json.readTree(wrongVer.body()).get("code").asText()).isEqualTo("VERSION_CONFLICT");

        HttpResponse<String> restore = postJson("/admin/" + quizId + "/visibility", admin,
                Map.of("version", 2, "published", true));
        assertThat(restore.statusCode()).isEqualTo(200);
        assertThat(json.readTree(restore.body()).get("status").asText()).isEqualTo("PUBLISHED");
        assertThat(json.readTree(restore.body()).get("version").asLong()).isEqualTo(3L);

        // §7.1.13 Limitation: legacy published quiz that fails current requirePublishable cannot be restored after unpublish
        UUID legacyId = createIncompleteDraft(teacher, "Legacy Published Quiz");
        jdbc.update("UPDATE toeic_quizzes SET published = true WHERE quiz_id = ?", legacyId);
        assertThat(postJson("/admin/" + legacyId + "/visibility", admin, Map.of("version", 0, "published", false))
                .statusCode()).isEqualTo(200);
        HttpResponse<String> legacyRestore = postJson("/admin/" + legacyId + "/visibility", admin,
                Map.of("version", 1, "published", true));
        assertThat(legacyRestore.statusCode()).isEqualTo(400);
    }

    // §7.1.4 Concurrency (real threads + CyclicBarrier, >= 5 rounds each)
    @Test
    void concurrencyReviewPublishVisibilityAndUpdateDraft() throws Exception {
        String admin = tokens.issue(UUID.randomUUID(), "ADMIN");
        try (var pool = Executors.newFixedThreadPool(2)) {
            // 1. review || publish (5 rounds)
            for (int i = 0; i < 5; i++) {
                String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
                UUID quizId = createPublishableDraft(teacher, "Race RevPub " + i);
                String sourceId = insertValidSource("src-race-rp-" + i + "-" + UUID.randomUUID(), "1", "NONE");
                insertQuizProvenance(quizId, sourceId, HASH_A, null, null);

                CyclicBarrier barrier = new CyclicBarrier(2);
                Future<HttpResponse<String>> fRev = pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return postJson("/" + quizId + "/provenance/review", teacher, Map.of("acknowledged", true));
                });
                Future<HttpResponse<String>> fPub = pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return postJson("/" + quizId + "/publish", teacher, Map.of("version", 0));
                });
                HttpResponse<String> rRev = fRev.get(20, TimeUnit.SECONDS);
                HttpResponse<String> rPub = fPub.get(20, TimeUnit.SECONDS);
                assertThat(rRev.statusCode()).isEqualTo(200);
                if (rPub.statusCode() == 200) {
                    assertThat(json.readTree(rRev.body()).get("alreadyReviewed").asBoolean()).isFalse();
                    assertThat(jdbc.queryForObject("SELECT published FROM toeic_quizzes WHERE quiz_id = ?",
                            Boolean.class, quizId)).isTrue();
                } else {
                    assertThat(rPub.statusCode()).isEqualTo(409);
                    assertThat(json.readTree(rPub.body()).get("code").asText()).isEqualTo("PROVENANCE_REVIEW_REQUIRED");
                    assertThat(jdbc.queryForObject("SELECT published FROM toeic_quizzes WHERE quiz_id = ?",
                            Boolean.class, quizId)).isFalse();
                }
            }

            // 2. review || review (5 rounds)
            for (int i = 0; i < 5; i++) {
                UUID teacherId = UUID.randomUUID();
                String teacher = tokens.issue(teacherId, "TEACHER");
                UUID quizId = createPublishableDraft(teacher, "Race RevRev " + i);
                String sourceId = insertValidSource("src-race-rr-" + i + "-" + UUID.randomUUID(), "1", "REQUIRED");
                insertQuizProvenance(quizId, sourceId, HASH_A, null, null);

                CyclicBarrier barrier = new CyclicBarrier(2);
                Future<HttpResponse<String>> f1 = pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return postJson("/" + quizId + "/provenance/review", teacher, Map.of("acknowledged", true));
                });
                Future<HttpResponse<String>> f2 = pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return postJson("/" + quizId + "/provenance/review", teacher, Map.of("acknowledged", true));
                });
                JsonNode b1 = json.readTree(f1.get(20, TimeUnit.SECONDS).body());
                JsonNode b2 = json.readTree(f2.get(20, TimeUnit.SECONDS).body());
                assertThat(b1.get("alreadyReviewed").asBoolean() ^ b2.get("alreadyReviewed").asBoolean()).isTrue();
                assertThat(b1.get("reviewedAt").asText()).isEqualTo(b2.get("reviewedAt").asText());
                assertThat(jdbc.queryForObject("SELECT version FROM toeic_quizzes WHERE quiz_id = ?",
                        Long.class, quizId)).isEqualTo(0L);
            }

            // 3. publish || Admin visibility (5 rounds)
            for (int i = 0; i < 5; i++) {
                String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
                UUID quizId = createPublishableDraft(teacher, "Race PubVis " + i);
                String sourceId = insertValidSource("src-race-pv-" + i + "-" + UUID.randomUUID(), "1", "NONE");
                insertQuizProvenance(quizId, sourceId, HASH_A, UUID.randomUUID(), APPROVED_AT);

                CyclicBarrier barrier = new CyclicBarrier(2);
                Future<HttpResponse<String>> fPub = pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return postJson("/" + quizId + "/publish", teacher, Map.of("version", 0));
                });
                Future<HttpResponse<String>> fVis = pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return postJson("/admin/" + quizId + "/visibility", admin, Map.of("version", 0, "published", true));
                });
                HttpResponse<String> rPub = fPub.get(20, TimeUnit.SECONDS);
                HttpResponse<String> rVis = fVis.get(20, TimeUnit.SECONDS);
                assertThat((rPub.statusCode() == 200) ^ (rVis.statusCode() == 200)).isTrue();
                if (rPub.statusCode() == 200) {
                    assertThat(rVis.statusCode()).isEqualTo(409);
                    assertThat(json.readTree(rVis.body()).get("code").asText()).isEqualTo("VERSION_CONFLICT");
                } else {
                    assertThat(rPub.statusCode()).isEqualTo(409);
                    assertThat(json.readTree(rPub.body()).get("code").asText()).isEqualTo("QUIZ_ALREADY_PUBLISHED");
                }
                assertThat(jdbc.queryForObject("SELECT version FROM toeic_quizzes WHERE quiz_id = ?",
                        Long.class, quizId)).isEqualTo(1L);
            }

            // 4. updateDraft || review (5 rounds) - never spurious 409; draft response matches DB
            for (int i = 0; i < 5; i++) {
                String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
                UUID quizId = createPublishableDraft(teacher, "Race DraftRev " + i);
                String sourceId = insertValidSource("src-race-dr-" + i + "-" + UUID.randomUUID(), "1", "REQUIRED");
                insertQuizProvenance(quizId, sourceId, HASH_A, null, null);

                CyclicBarrier barrier = new CyclicBarrier(2);
                Future<HttpResponse<String>> fDraft = pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return putJson("/" + quizId + "/draft", teacher, Map.of(
                            "version", 0,
                            "quiz", publishableQuizPayload("Updated Title " + System.nanoTime())
                    ));
                });
                Future<HttpResponse<String>> fRev = pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return postJson("/" + quizId + "/provenance/review", teacher, Map.of("acknowledged", true));
                });
                HttpResponse<String> rDraft = fDraft.get(20, TimeUnit.SECONDS);
                HttpResponse<String> rRev = fRev.get(20, TimeUnit.SECONDS);
                assertThat(rDraft.statusCode()).isEqualTo(200);
                assertThat(rRev.statusCode()).isEqualTo(200);
                // Publish with version 1 (from updateDraft) must succeed without version conflict from review
                assertThat(postJson("/" + quizId + "/publish", teacher, Map.of("version", 1)).statusCode())
                        .isEqualTo(200);
            }
        }
    }

    // §7.1.5 Idempotent review & post-publish review
    @Test
    void reviewIsIdempotentBeforeAndAfterPublishAndDoesNotIncrementVersion() throws Exception {
        String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
        UUID quizId = createPublishableDraft(teacher, "Idempotent Review");
        String sourceId = insertValidSource("src-idem-" + UUID.randomUUID(), "1", "REQUIRED");
        insertQuizProvenance(quizId, sourceId, HASH_A, null, null);

        HttpResponse<String> first = postJson("/" + quizId + "/provenance/review", teacher, Map.of("acknowledged", true));
        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(first.headers().firstValue(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        JsonNode firstBody = json.readTree(first.body());
        assertThat(firstBody.get("reviewed").asBoolean()).isTrue();
        assertThat(firstBody.get("alreadyReviewed").asBoolean()).isFalse();
        String reviewedAt = firstBody.get("reviewedAt").asText();

        HttpResponse<String> second = postJson("/" + quizId + "/provenance/review", teacher, Map.of("acknowledged", true));
        assertThat(second.statusCode()).isEqualTo(200);
        JsonNode secondBody = json.readTree(second.body());
        assertThat(secondBody.get("alreadyReviewed").asBoolean()).isTrue();
        assertThat(secondBody.get("reviewedAt").asText()).isEqualTo(reviewedAt);

        // Quiz version stayed 0 so publish with version 0 succeeds
        assertThat(postJson("/" + quizId + "/publish", teacher, Map.of("version", 0)).statusCode()).isEqualTo(200);

        // Repeat review after publish still returns 200 alreadyReviewed=true
        HttpResponse<String> third = postJson("/" + quizId + "/provenance/review", teacher, Map.of("acknowledged", true));
        assertThat(third.statusCode()).isEqualTo(200);
        assertThat(json.readTree(third.body()).get("alreadyReviewed").asBoolean()).isTrue();
        assertThat(json.readTree(third.body()).get("reviewedAt").asText()).isEqualTo(reviewedAt);
    }

    // §7.1.6 Strict body validation
    @Test
    void reviewRejectsNonBooleanTrueBodiesWith400AndLeavesDbUnchanged() throws Exception {
        String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
        UUID quizId = createPublishableDraft(teacher, "Strict Body");
        String sourceId = insertValidSource("src-strict-" + UUID.randomUUID(), "1", "REQUIRED");
        insertQuizProvenance(quizId, sourceId, HASH_A, null, null);

        for (String rawBody : List.of(
                "{\"acknowledged\":\"true\"}",
                "{\"acknowledged\":1}",
                "{\"acknowledged\":false}",
                "{\"acknowledged\":null}",
                "null",
                "{}",
                "[]",
                ""
        )) {
            HttpResponse<String> resp = postRaw("/" + quizId + "/provenance/review", teacher, rawBody);
            assertThat(resp.statusCode()).as("body=%s", rawBody).isEqualTo(400);
        }
        assertThat(contentProvenance.findByResource("QUIZ", quizId).orElseThrow().reviewedAt()).isNull();
    }

    // §7.1.7, §7.1.8, §7.1.15 Error order & authz & 409 codes
    @Test
    void reviewErrorOrderAuthzAnd409Codes() throws Exception {
        String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
        String otherTeacher = tokens.issue(UUID.randomUUID(), "TEACHER");
        String admin = tokens.issue(UUID.randomUUID(), "ADMIN");
        String learner = tokens.issue(UUID.randomUUID(), "LEARNER");

        UUID manualQuiz = createPublishableDraft(teacher, "Manual Quiz");
        UUID orphanPublished = createPublishableDraft(teacher, "Orphan Published");
        String sourceId = insertValidSource("src-err-" + UUID.randomUUID(), "1", "REQUIRED");
        insertQuizProvenance(orphanPublished, sourceId, HASH_A, null, null);
        jdbc.update("UPDATE toeic_quizzes SET published = true WHERE quiz_id = ?", orphanPublished);

        // §2.0 MVC 400 before 401
        assertThat(postRaw("/not-a-uuid/provenance/review", null, "{\"acknowledged\":true}").statusCode())
                .isEqualTo(400);
        // Valid UUID + no token -> 401
        assertThat(postJson("/" + manualQuiz + "/provenance/review", null, Map.of("acknowledged", true)).statusCode())
                .isEqualTo(401);
        // Valid UUID + invalid JSON syntax + valid token -> 400
        assertThat(postRaw("/" + manualQuiz + "/provenance/review", teacher, "{bad").statusCode())
                .isEqualTo(400);
        // Missing content:write -> 403
        assertThat(postJson("/" + manualQuiz + "/provenance/review", learner, Map.of("acknowledged", true)).statusCode())
                .isEqualTo(403);
        // Not owner / Admin not owner / nonexistent -> 404 (even if body is semantically invalid!)
        assertThat(postJson("/" + manualQuiz + "/provenance/review", otherTeacher, Map.of("acknowledged", false)).statusCode())
                .isEqualTo(404);
        assertThat(postJson("/" + manualQuiz + "/provenance/review", admin, Map.of("acknowledged", true)).statusCode())
                .isEqualTo(404);
        assertThat(postJson("/" + UUID.randomUUID() + "/provenance/review", teacher, Map.of("acknowledged", true)).statusCode())
                .isEqualTo(404);

        // Manual quiz -> 409 PROVENANCE_NOT_APPLICABLE
        HttpResponse<String> notApp = postJson("/" + manualQuiz + "/provenance/review", teacher, Map.of("acknowledged", true));
        assertThat(notApp.statusCode()).isEqualTo(409);
        assertThat(json.readTree(notApp.body()).get("code").asText()).isEqualTo("PROVENANCE_NOT_APPLICABLE");

        // Orphan published -> 409 QUIZ_ALREADY_PUBLISHED
        HttpResponse<String> orphan = postJson("/" + orphanPublished + "/provenance/review", teacher, Map.of("acknowledged", true));
        assertThat(orphan.statusCode()).isEqualTo(409);
        assertThat(json.readTree(orphan.body()).get("code").asText()).isEqualTo("QUIZ_ALREADY_PUBLISHED");
        assertThat(contentProvenance.findByResource("QUIZ", orphanPublished).orElseThrow().reviewedAt()).isNull();
    }

    // §7.1.9, §7.1.16, §7.1.18 DTO fields, nullable matrix, no metadata leakage, cache-control
    @Test
    void dtoFieldsNullableMatrixAndNoMetadataLeakage() throws Exception {
        String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
        String admin = tokens.issue(UUID.randomUUID(), "ADMIN");

        UUID manualId = createPublishableDraft(teacher, "00 Manual");
        UUID reqId = createPublishableDraft(teacher, "01 Imported Required");
        UUID noneId = createPublishableDraft(teacher, "02 Imported None");
        UUID otherAttrId = createPublishableDraft(teacher, "03 Imported Other Attr");

        String srcReq = insertValidSource("src-req-" + UUID.randomUUID(), "2", "REQUIRED");
        String srcNone = insertValidSource("src-none-" + UUID.randomUUID(), "3", "NONE");
        String srcOther = insertValidSource("src-other-" + UUID.randomUUID(), "4", "CUSTOM");

        insertQuizProvenance(reqId, srcReq, HASH_A, null, null);
        insertQuizProvenance(noneId, srcNone, HASH_A, UUID.randomUUID(), APPROVED_AT);
        insertQuizProvenance(otherAttrId, srcOther, HASH_B, null, null);

        // Mine list + Cache-Control
        HttpResponse<String> mineResp = get("/mine", teacher);
        assertThat(mineResp.statusCode()).isEqualTo(200);
        assertThat(mineResp.headers().firstValue(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        JsonNode mine = json.readTree(mineResp.body());
        assertThat(mine).hasSize(4);

        // Manual: provenance == null
        assertThat(mine.get(0).get("provenance").isNull()).isTrue();

        // Imported unreviewed REQUIRED
        JsonNode reqProv = mine.get(1).get("provenance");
        assertExactKeys(reqProv, Set.of("reviewRequired", "reviewedAt", "recordVersion", "source"));
        assertThat(reqProv.get("reviewRequired").asBoolean()).isTrue();
        assertThat(reqProv.get("reviewedAt").isNull()).isTrue();
        assertThat(reqProv.get("recordVersion").asText()).isEqualTo(expectedRecordVersion(srcReq, HASH_A));
        JsonNode reqSource = reqProv.get("source");
        assertExactKeys(reqSource, Set.of("sourceId", "revision", "kind", "licenseSpdx",
                "licenseTextSha256", "attributionRequired", "approvedAt", "metadata"));
        assertThat(reqSource.get("sourceId").asText()).doesNotContain("@");
        assertThat(reqSource.get("attributionRequired").asBoolean()).isTrue();

        // Imported reviewed NONE
        JsonNode noneProv = mine.get(2).get("provenance");
        assertThat(noneProv.get("reviewRequired").asBoolean()).isFalse();
        assertThat(noneProv.get("reviewedAt").isNull()).isFalse();
        assertThat(noneProv.get("source").get("attributionRequired").asBoolean()).isFalse();

        assertThat(reqSource.get("metadata").isNull()).isTrue();
        assertThat(noneProv.at("/source/metadata").isNull()).isTrue();

        jdbc.update("""
                UPDATE content_sources
                SET metadata_recorded = true, name = ?, url = ?, retrieved_at = ?, attribution_text = ?
                WHERE source_id = ?
                """, "Fictional source", "https://example.test/fixture", APPROVED_AT.minusDays(2),
                "<script>fictional credit</script>", srcReq);
        jdbc.update("""
                UPDATE content_sources
                SET metadata_recorded = true, name = ?, url = ?, retrieved_at = ?
                WHERE source_id = ?
                """, "Fictional source without credit", "https://example.test/no-credit",
                APPROVED_AT.minusDays(1), srcNone);
        var metadata = json.readTree(get("/" + reqId + "/draft", teacher).body())
                .at("/quiz/provenance/source/metadata");
        assertExactKeys(metadata, Set.of("name", "url", "retrievedAt", "attributionText"));
        assertThat(metadata.get("name").asText()).isEqualTo("Fictional source");
        assertThat(metadata.get("url").asText()).isEqualTo("https://example.test/fixture");
        assertThat(OffsetDateTime.parse(metadata.get("retrievedAt").asText())).isEqualTo(APPROVED_AT.minusDays(2));
        assertThat(metadata.get("attributionText").asText()).isEqualTo("<script>fictional credit</script>");
        assertThat(json.readTree(get("/mine", teacher).body()).at("/1/provenance/source/metadata"))
                .isEqualTo(metadata);
        assertThat(json.readTree(get("/" + noneId + "/draft", teacher).body())
                .at("/quiz/provenance/source/metadata/attributionText").isNull()).isTrue();

        // Imported OTHER attribution -> null
        JsonNode otherProv = mine.get(3).get("provenance");
        assertThat(otherProv.get("source").get("attributionRequired").isNull()).isTrue();
        assertThat(otherProv.get("recordVersion").asText()).isNotEqualTo(reqProv.get("recordVersion").asText());

        // Draft GET & PUT & POST have no-store and no forbidden fields
        HttpResponse<String> draftGet = get("/" + reqId + "/draft", teacher);
        assertThat(draftGet.headers().firstValue(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertNoForbiddenMetadata(draftGet.body());
        assertNoForbiddenMetadata(mineResp.body());

        // Publish noneId (already reviewed) -> public & admin views do NOT leak source metadata
        assertThat(postJson("/" + noneId + "/publish", teacher, Map.of("version", 0)).statusCode()).isEqualTo(200);
        HttpResponse<String> publicDetail = get("/" + noneId, null);
        assertThat(publicDetail.statusCode()).isEqualTo(200);
        assertThat(publicDetail.body()).doesNotContain("provenance");
        assertNoSourceMetadata(publicDetail.body());

        HttpResponse<String> adminDetail = get("/admin/" + reqId, admin);
        assertThat(adminDetail.statusCode()).isEqualTo(200);
        assertThat(json.readTree(adminDetail.body()).at("/quiz/provenanceStatus").asText()).isEqualTo("REVIEW_REQUIRED");
        assertThat(json.readTree(adminDetail.body()).at("/quiz/provenance").isMissingNode()).isTrue();
        assertNoSourceMetadata(adminDetail.body());

        HttpResponse<String> adminList = get("/admin?q=Imported", admin);
        assertThat(adminList.statusCode()).isEqualTo(200);
        assertNoSourceMetadata(adminList.body());
    }

    // §7.1.10 No N+1 queries on mine & admin
    @Test
    void noNPlusOneQueriesForMineAndAdminListWith50Quizzes() throws Exception {
        String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
        String admin = tokens.issue(UUID.randomUUID(), "ADMIN");
        String src = insertValidSource("src-n1-" + UUID.randomUUID(), "1", "NONE");
        String prefix = "N1Quiz-" + UUID.randomUUID();
        for (int i = 0; i < 50; i++) {
            UUID qid = createPublishableDraft(teacher, prefix + "-" + i);
            if (i % 2 == 0) {
                insertQuizProvenance(qid, src, HASH_A, null, null);
            }
        }

        SqlCounterConfig.SQL_COUNT.set(0);
        HttpResponse<String> mineResp = get("/mine", teacher);
        int mineQueries = SqlCounterConfig.SQL_COUNT.get();
        assertThat(mineResp.statusCode()).isEqualTo(200);
        assertThat(json.readTree(mineResp.body())).hasSize(50);
        // quizzes + questionCounts + provenanceBatch (+ optional auth/tx overhead) <= 6 regardless of 50 quizzes
        assertThat(mineQueries).isLessThanOrEqualTo(6);

        SqlCounterConfig.SQL_COUNT.set(0);
        HttpResponse<String> adminResp = get("/admin?q=" + prefix, admin);
        int adminQueries = SqlCounterConfig.SQL_COUNT.get();
        assertThat(adminResp.statusCode()).isEqualTo(200);
        assertThat(json.readTree(adminResp.body()).get("quizzes")).hasSize(20);
        assertThat(adminQueries).isLessThanOrEqualTo(6);
    }

    // §7.1.11 Regression: manual quiz publish and POST /quizzes create unchanged
    @Test
    void manualCreateAndPublishRegressionUnchanged() throws Exception {
        String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
        UUID manualDraft = createPublishableDraft(teacher, "Manual Publish");
        HttpResponse<String> pub = postJson("/" + manualDraft + "/publish", teacher, Map.of("version", 0));
        assertThat(pub.statusCode()).isEqualTo(200);
        assertThat(json.readTree(pub.body()).get("provenance").isNull()).isTrue();

        HttpResponse<String> directCreate = postJson("", teacher, publishableQuizPayload("Direct Create"));
        assertThat(directCreate.statusCode()).isEqualTo(200);
        assertThat(json.readTree(directCreate.body()).get("id").asText()).isNotBlank();
    }

    // §7.1.12 Upsert invariant §6.2 (4 QUIZ cases + LESSON unchanged)
    @Test
    void upsertPreservesOrResetsReviewedFieldsForQuizAndKeepsLessonUnchanged() {
        String src1 = insertValidSource("src-up1-" + UUID.randomUUID(), "1", "NONE");
        String src2 = insertValidSource("src-up2-" + UUID.randomUUID(), "1", "NONE");
        UUID quizId = UUID.randomUUID();
        UUID reviewer = UUID.randomUUID();
        OffsetDateTime reviewedAt = OffsetDateTime.parse("2026-12-02T10:00:00Z");

        // Initial insert sets reviewed_*
        contentProvenance.upsert(new ContentProvenance(
                "QUIZ", quizId, src1, "item-1", HASH_A, "CC-BY-4.0", "NONE", false, "[]",
                APPROVED_AT, reviewer, reviewedAt));

        // 1. Same source_id and content_hash -> preserves existing reviewed_by & reviewed_at even when EXCLUDED is null
        contentProvenance.upsert(new ContentProvenance(
                "QUIZ", quizId, src1, "item-1-upd", HASH_A, "MIT", "REQUIRED", true, "[]",
                APPROVED_AT, null, null));
        ContentProvenance afterSame = contentProvenance.findByResource("QUIZ", quizId).orElseThrow();
        assertThat(afterSame.reviewedBy()).isEqualTo(reviewer);
        assertThat(afterSame.reviewedAt()).isEqualTo(reviewedAt);
        assertThat(afterSame.licenseSpdx()).isEqualTo("MIT");

        // 2. Change source_id -> both reviewed_by and reviewed_at become NULL
        contentProvenance.upsert(new ContentProvenance(
                "QUIZ", quizId, src2, "item-1", HASH_A, "MIT", "REQUIRED", true, "[]",
                APPROVED_AT, UUID.randomUUID(), APPROVED_AT));
        ContentProvenance afterSrcChange = contentProvenance.findByResource("QUIZ", quizId).orElseThrow();
        assertThat(afterSrcChange.reviewedBy()).isNull();
        assertThat(afterSrcChange.reviewedAt()).isNull();

        // Restore reviewed_* via CAS, then 3. Change content_hash -> both become NULL
        contentProvenance.markReviewedIfUnreviewed(quizId, reviewer);
        assertThat(contentProvenance.findByResource("QUIZ", quizId).orElseThrow().reviewedAt()).isNotNull();
        contentProvenance.upsert(new ContentProvenance(
                "QUIZ", quizId, src2, "item-1", HASH_B, "MIT", "REQUIRED", true, "[]",
                APPROVED_AT, UUID.randomUUID(), APPROVED_AT));
        ContentProvenance afterHashChange = contentProvenance.findByResource("QUIZ", quizId).orElseThrow();
        assertThat(afterHashChange.reviewedBy()).isNull();
        assertThat(afterHashChange.reviewedAt()).isNull();

        // Restore reviewed_* via CAS, then 4. Change both -> both become NULL
        contentProvenance.markReviewedIfUnreviewed(quizId, reviewer);
        contentProvenance.upsert(new ContentProvenance(
                "QUIZ", quizId, src1, "item-1", HASH_A, "MIT", "REQUIRED", true, "[]",
                APPROVED_AT, UUID.randomUUID(), APPROVED_AT));
        ContentProvenance afterBothChange = contentProvenance.findByResource("QUIZ", quizId).orElseThrow();
        assertThat(afterBothChange.reviewedBy()).isNull();
        assertThat(afterBothChange.reviewedAt()).isNull();

        // 5. LESSON keeps old EXCLUDED.reviewed_* behavior
        UUID lessonId = UUID.randomUUID();
        contentProvenance.upsert(new ContentProvenance(
                "LESSON", lessonId, src1, "lesson-1", HASH_A, "MIT", "NONE", false, "[]",
                APPROVED_AT, reviewer, reviewedAt));
        contentProvenance.upsert(new ContentProvenance(
                "LESSON", lessonId, src1, "lesson-1", HASH_A, "MIT", "NONE", false, "[]",
                APPROVED_AT, null, null));
        ContentProvenance lessonAfter = contentProvenance.findByResource("LESSON", lessonId).orElseThrow();
        assertThat(lessonAfter.reviewedBy()).isNull();
        assertThat(lessonAfter.reviewedAt()).isNull();
    }

    // §7.1.14 & §7.1.17 HTTP 409 contract, non-QuizController isolation, and invalid source profile rejection
    @Test
    void http409ContractAdviceIsolationAndInvalidSourceRejectedByBackend() throws Exception {
        String teacher = tokens.issue(UUID.randomUUID(), "TEACHER");
        String admin = tokens.issue(UUID.randomUUID(), "ADMIN");

        // Invalid source profile: bad license_text_sha256 -> source=null, reviewRequired=true, review -> 409 PROVENANCE_SOURCE_UNAVAILABLE
        UUID badShaQuiz = createPublishableDraft(teacher, "Bad Source Sha");
        String badSrc = "src-badsha-" + UUID.randomUUID() + "@1";
        contentSources.insert(new ContentSource(
                badSrc, "src-badsha", "LICENSED", "", "1", APPROVED_AT,
                "CC-BY-4.0", "not-64-hex", "REQUIRED", "REF", APPROVED_AT));
        insertQuizProvenance(badShaQuiz, badSrc, HASH_A, null, null);

        JsonNode badDraft = json.readTree(get("/" + badShaQuiz + "/draft", teacher).body());
        assertThat(badDraft.at("/quiz/provenance/source").isNull()).isTrue();
        assertThat(badDraft.at("/quiz/provenance/reviewRequired").asBoolean()).isTrue();

        HttpResponse<String> badRev = postJson("/" + badShaQuiz + "/provenance/review", teacher, Map.of("acknowledged", true));
        assertThat(badRev.statusCode()).isEqualTo(409);
        assertThat(badRev.headers().firstValue(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(json.readTree(badRev.body()).get("code").asText()).isEqualTo("PROVENANCE_SOURCE_UNAVAILABLE");
        assertThat(contentProvenance.findByResource("QUIZ", badShaQuiz).orElseThrow().reviewedAt()).isNull();

        // Already-reviewed quiz whose source later becomes invalid (blank license_spdx) -> publish & visibility return 409 PROVENANCE_SOURCE_UNAVAILABLE, repeat review still 200
        UUID lostSrcQuiz = createPublishableDraft(teacher, "Lost Source After Review");
        String lostSrc = insertValidSource("src-lost-" + UUID.randomUUID(), "1", "NONE");
        insertQuizProvenance(lostSrcQuiz, lostSrc, HASH_A, UUID.randomUUID(), APPROVED_AT);
        jdbc.update("UPDATE content_sources SET license_spdx = '' WHERE source_id = ?", lostSrc);

        HttpResponse<String> pubLost = postJson("/" + lostSrcQuiz + "/publish", teacher, Map.of("version", 0));
        assertThat(pubLost.statusCode()).isEqualTo(409);
        assertThat(json.readTree(pubLost.body()).get("code").asText()).isEqualTo("PROVENANCE_SOURCE_UNAVAILABLE");

        HttpResponse<String> visLost = postJson("/admin/" + lostSrcQuiz + "/visibility", admin, Map.of("version", 0, "published", true));
        assertThat(visLost.statusCode()).isEqualTo(409);
        assertThat(json.readTree(visLost.body()).get("code").asText()).isEqualTo("PROVENANCE_SOURCE_UNAVAILABLE");

        HttpResponse<String> repeatRevLost = postJson("/" + lostSrcQuiz + "/provenance/review", teacher, Map.of("acknowledged", true));
        assertThat(repeatRevLost.statusCode()).isEqualTo(200);
        assertThat(json.readTree(repeatRevLost.body()).get("alreadyReviewed").asBoolean()).isTrue();

        // §7.1.14: 400 from requirePublishable keeps include-message=never (no message or code in error body)
        UUID incompleteId = createIncompleteDraft(teacher, "Incomplete 400 Snapshot");
        HttpResponse<String> err400 = postJson("/" + incompleteId + "/publish", teacher, Map.of("version", 0));
        assertThat(err400.statusCode()).isEqualTo(400);
        JsonNode err400Node = json.readTree(err400.body());
        assertThat(err400Node.has("message")).isFalse();
        assertThat(err400Node.has("code")).isFalse();
        assertThat(err400Node.get("status").asInt()).isEqualTo(400);

        // Advice does not affect other controllers (e.g. ImportController returns its own error format when disabled -> 404 IMPORT_DISABLED)
        HttpResponse<String> otherCtrl = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ms/v1/contents/imports/" + UUID.randomUUID()))
                        .header("Authorization", "Bearer " + teacher)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(otherCtrl.statusCode()).isEqualTo(404);
        assertThat(json.readTree(otherCtrl.body()).get("code").asText()).isEqualTo("IMPORT_DISABLED");
    }

    private UUID createPublishableDraft(String bearer, String title) throws Exception {
        HttpResponse<String> resp = postJson("/drafts", bearer, publishableQuizPayload(title));
        assertThat(resp.statusCode()).isEqualTo(200);
        return UUID.fromString(json.readTree(resp.body()).at("/quiz/id").asText());
    }

    private UUID createIncompleteDraft(String bearer, String title) throws Exception {
        Map<String, Object> payload = Map.of(
                "title", title,
                "part", 5,
                "premium", false,
                "questions", List.of(Map.of(
                        "prompt", "Choose the best answer.",
                        "a", "Option A",
                        "b", "Option B",
                        "c", "Option C",
                        "d", "Option D",
                        "answer", "A",
                        "explanation", ""
                ))
        );
        HttpResponse<String> resp = postJson("/drafts", bearer, payload);
        assertThat(resp.statusCode()).isEqualTo(200);
        return UUID.fromString(json.readTree(resp.body()).at("/quiz/id").asText());
    }

    private static Map<String, Object> publishableQuizPayload(String title) {
        return Map.of(
                "title", title,
                "part", 5,
                "premium", false,
                "questions", List.of(Map.of(
                        "prompt", "Choose the best answer.",
                        "a", "Option A",
                        "b", "Option B",
                        "c", "Option C",
                        "d", "Option D",
                        "answer", "A",
                        "explanation", "Option A is grammatically correct."
                ))
        );
    }

    private String insertValidSource(String sourceId, String revision, String attribution) {
        String composite = sourceId + "@" + revision;
        contentSources.insert(new ContentSource(
                composite, sourceId, "LICENSED", "", revision, APPROVED_AT,
                "CC-BY-4.0", LICENSE_SHA, attribution, "APPROVAL-REF-SECRET", APPROVED_AT));
        return composite;
    }

    private void insertQuizProvenance(UUID quizId, String sourceId, String contentHash,
                                      UUID reviewedBy, OffsetDateTime reviewedAt) {
        contentProvenance.upsert(new ContentProvenance(
                "QUIZ", quizId, sourceId, "quiz-item-1", contentHash,
                "CC-BY-4.0", "REQUIRED", false, "[]", APPROVED_AT, reviewedBy, reviewedAt));
    }

    private static void assertExactKeys(JsonNode node, Set<String> expected) {
        Set<String> actual = new HashSet<>();
        node.propertyNames().forEach(actual::add);
        assertThat(actual).isEqualTo(expected);
    }

    private static void assertNoForbiddenMetadata(String body) {
        for (String forbidden : List.of("approvalRef", "approval_ref", "APPROVAL-REF-SECRET",
                "retrieved_at", "contentHash", "content_hash",
                "transforms", "reviewedBy", "reviewed_by", "thirdParty", "third_party", HASH_A, HASH_B)) {
            assertThat(body).doesNotContain(forbidden);
        }
    }

    private static void assertNoSourceMetadata(String body) {
        assertNoForbiddenMetadata(body);
        assertThat(body).doesNotContain("\"metadata\"", "retrievedAt", "attributionText", "https://example.test/");
    }

    private static String expectedRecordVersion(String sourceId, String contentHash) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((sourceId + "|" + contentHash).getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest).substring(0, 12);
    }

    private HttpResponse<String> get(String path, String bearer) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + ROOT + path))
                .GET();
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String path, String bearer, Object body) throws Exception {
        return postRaw(path, bearer, json.writeValueAsString(body));
    }

    private HttpResponse<String> putJson(String path, String bearer, Object body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + ROOT + path))
                .header("Content-Type", "application/json");
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        builder.PUT(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postRaw(String path, String bearer, String rawBody) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + ROOT + path))
                .header("Content-Type", "application/json");
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        builder.POST(HttpRequest.BodyPublishers.ofString(rawBody));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
