package com.toeic.content.entrypoints;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpServer;
import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.core.Quiz;
import com.toeic.content.core.QuizQuestion;
import com.toeic.content.data.persistence.QuizQuestionRepo;
import com.toeic.content.data.persistence.QuizRepo;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class ProContentProtectionDatabaseIT {

    private static final String JWT_SECRET = "test-jwt-secret-must-be-at-least-32-bytes-long";
    private static final String INTERNAL_KEY = "test-internal-key-for-it";

    private static HttpServer membershipServer;
    private static final AtomicInteger membershipStatus = new AtomicInteger(200);
    private static final AtomicReference<String> membershipBody =
            new AtomicReference<>("{\"planCode\":\"FREE\",\"maxPracticePerDay\":10}");
    private static final AtomicInteger membershipCallCount = new AtomicInteger(0);
    private static final AtomicReference<Runnable> onMembershipRequest = new AtomicReference<>();

    @TempDir
    static Path tempMediaDir;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        if (membershipServer == null) {
            membershipServer = HttpServer.create(new InetSocketAddress(0), 0);
            membershipServer.createContext("/", exchange -> {
                membershipCallCount.incrementAndGet();
                Runnable hook = onMembershipRequest.get();
                if (hook != null) {
                    hook.run();
                }
                byte[] bytes = membershipBody.get().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(membershipStatus.get(), bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            membershipServer.start();
        }
        registry.add("spring.datasource.url",
                () -> envOr("TOEIC_CONTENT_TEST_DB_URL", "jdbc:postgresql://127.0.0.1:55433/phase3b_content_test"));
        registry.add("spring.datasource.username", () -> envOr("TOEIC_CONTENT_TEST_DB_USER", "t1"));
        registry.add("spring.datasource.password", () -> envOr("TOEIC_CONTENT_TEST_DB_PASSWORD", "postgres"));
        registry.add("auth.jwt-secret", () -> JWT_SECRET);
        registry.add("services.internal-key", () -> INTERNAL_KEY);
        registry.add("services.membership-url", () -> "http://localhost:" + membershipServer.getAddress().getPort());
        registry.add("media.storage.dir", () -> tempMediaDir.toAbsolutePath().toString());
    }

    private static String envOr(String name, String fallback) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? fallback : value;
    }

    @AfterAll
    static void stopServer() {
        if (membershipServer != null) {
            membershipServer.stop(0);
            membershipServer = null;
        }
    }

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private QuizRepo quizRepo;

    @Autowired
    private QuizQuestionRepo questionRepo;

    @Autowired
    private javax.sql.DataSource dataSource;

    private MockMvc mvc;
    private TokenService tokens;

    private UUID ownerId;
    private UUID learnerId;
    private UUID adminId;
    private UUID freeQuizId;
    private UUID proQuizId;
    private UUID proQuestionId;
    private UUID draftQuizId;

    @BeforeEach
    void setUp() throws IOException {
        mvc = MockMvcBuilders.webAppContextSetup(wac).build();
        tokens = new TokenService(JWT_SECRET, new ObjectMapper());
        membershipStatus.set(200);
        membershipBody.set("{\"planCode\":\"FREE\",\"maxPracticePerDay\":10}");
        membershipCallCount.set(0);
        onMembershipRequest.set(null);

        jdbc.execute("TRUNCATE TABLE quiz_media_links, quiz_media, toeic_questions, toeic_quizzes CASCADE");

        ownerId = UUID.randomUUID();
        learnerId = UUID.randomUUID();
        adminId = UUID.randomUUID();

        freeQuizId = insertQuiz(ownerId, "Free Listening Quiz", 1, false, true);
        insertQuestion(freeQuizId, "FREE_SECRET_PROMPT", "A", "FREE_EXPLANATION",
                "/ms/v1/contents/media/free-audio.mp3", null);

        proQuizId = insertQuiz(ownerId, "PRO Reading & Listening", 6, true, true);
        proQuestionId = insertQuestion(proQuizId, "PRO_SECRET_PROMPT", "B", "PRO_SECRET_EXPLANATION",
                "/ms/v1/contents/media/pro-audio.mp3", "/ms/v1/contents/media/pro-image.png");

        draftQuizId = insertQuiz(ownerId, "Draft PRO Quiz", 5, true, false);
        insertQuestion(draftQuizId, "DRAFT_SECRET_PROMPT", "C", "DRAFT_EXPLANATION", null, null);
    }

    @Test
    void freePublishedQuizReturnsFullWithoutCallingMembership() throws Exception {
        mvc.perform(get("/ms/v1/contents/quizzes/{id}", freeQuizId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quiz.id", is(freeQuizId.toString())))
                .andExpect(jsonPath("$.quiz.premium", is(false)))
                .andExpect(jsonPath("$.access", is("FULL")))
                .andExpect(jsonPath("$.accessReason", nullValue()))
                .andExpect(jsonPath("$.questions", hasSize(1)))
                .andExpect(jsonPath("$.questions[0].prompt", is("FREE_SECRET_PROMPT")))
                .andExpect(jsonPath("$.questions[0].mediaAccess", is("PUBLIC")))
                .andExpect(jsonPath("$.questions[0].audioUrl", is("/ms/v1/contents/media/free-audio.mp3")))
                .andExpect(content().string(not(containsString("FREE_EXPLANATION"))));

        assertEquals(0, membershipCallCount.get());
    }

    @Test
    void proQuizGuestReturnsMetadataOnlyLoginRequiredWithoutCallingMembership() throws Exception {
        mvc.perform(get("/ms/v1/contents/quizzes/{id}", proQuizId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quiz.id", is(proQuizId.toString())))
                .andExpect(jsonPath("$.quiz.premium", is(true)))
                .andExpect(jsonPath("$.quiz.count", is(1)))
                .andExpect(jsonPath("$.access", is("METADATA_ONLY")))
                .andExpect(jsonPath("$.accessReason", is("LOGIN_REQUIRED")))
                .andExpect(jsonPath("$.questions", empty()))
                .andExpect(content().string(not(containsString("PRO_SECRET_PROMPT"))))
                .andExpect(content().string(not(containsString("PRO_SECRET_EXPLANATION"))))
                .andExpect(content().string(not(containsString("pro-audio.mp3"))));

        assertEquals(0, membershipCallCount.get());
    }

    @Test
    void proQuizInvalidJwtTreatedAsGuestMetadataOnlyNot503() throws Exception {
        membershipStatus.set(500);
        mvc.perform(get("/ms/v1/contents/quizzes/{id}", proQuizId)
                        .header("Authorization", "Bearer invalid.jwt.token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access", is("METADATA_ONLY")))
                .andExpect(jsonPath("$.accessReason", is("LOGIN_REQUIRED")))
                .andExpect(jsonPath("$.questions", empty()));

        assertEquals(0, membershipCallCount.get());
    }

    @Test
    void proQuizFreeLearnerReturnsMetadataOnlyPremiumRequired() throws Exception {
        String learnerJwt = bearer(learnerId, "LEARNER", List.of());
        mvc.perform(get("/ms/v1/contents/quizzes/{id}", proQuizId)
                        .header("Authorization", learnerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access", is("METADATA_ONLY")))
                .andExpect(jsonPath("$.accessReason", is("PREMIUM_REQUIRED")))
                .andExpect(jsonPath("$.questions", empty()))
                .andExpect(content().string(not(containsString("PRO_SECRET_PROMPT"))));

        assertEquals(1, membershipCallCount.get());
    }

    @Test
    void proQuizProLearnerReturnsFullWithContextualMediaUrlsAndNoAnswers() throws Exception {
        membershipBody.set("{\"planCode\":\"PRO\",\"maxPracticePerDay\":999}");
        String learnerJwt = bearer(learnerId, "LEARNER", List.of());

        mvc.perform(get("/ms/v1/contents/quizzes/{id}", proQuizId)
                        .header("Authorization", learnerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access", is("FULL")))
                .andExpect(jsonPath("$.accessReason", nullValue()))
                .andExpect(jsonPath("$.questions", hasSize(1)))
                .andExpect(jsonPath("$.questions[0].prompt", is("PRO_SECRET_PROMPT")))
                .andExpect(jsonPath("$.questions[0].mediaAccess", is("AUTH")))
                .andExpect(jsonPath("$.questions[0].audioUrl",
                        is("/ms/v1/contents/quizzes/" + proQuizId + "/questions/" + proQuestionId + "/media/audio")))
                .andExpect(jsonPath("$.questions[0].imageUrl",
                        is("/ms/v1/contents/quizzes/" + proQuizId + "/questions/" + proQuestionId + "/media/image")))
                .andExpect(content().string(not(containsString("PRO_SECRET_EXPLANATION"))));
    }

    @Test
    void proQuizAdminAndOwnerOnPublicEndpointHaveNoBypass() throws Exception {
        String adminJwt = bearer(adminId, "ADMIN", List.of("rbac:manage"));
        String ownerJwt = bearer(ownerId, "TEACHER", List.of("content:write"));

        mvc.perform(get("/ms/v1/contents/quizzes/{id}", proQuizId)
                        .header("Authorization", adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access", is("METADATA_ONLY")))
                .andExpect(jsonPath("$.accessReason", is("PREMIUM_REQUIRED")));

        mvc.perform(get("/ms/v1/contents/quizzes/{id}", proQuizId)
                        .header("Authorization", ownerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access", is("METADATA_ONLY")))
                .andExpect(jsonPath("$.accessReason", is("PREMIUM_REQUIRED")));
    }

    @Test
    void proQuizDoesNotHoldDbConnectionDuringMembershipCall() throws Exception {
        String learnerJwt = bearer(learnerId, "LEARNER", List.of());
        AtomicInteger activeConnectionsDuringCall = new AtomicInteger(-1);
        onMembershipRequest.set(() -> {
            if (dataSource instanceof HikariDataSource hikari && hikari.getHikariPoolMXBean() != null) {
                activeConnectionsDuringCall.set(hikari.getHikariPoolMXBean().getActiveConnections());
            }
        });

        mvc.perform(get("/ms/v1/contents/quizzes/{id}", proQuizId)
                        .header("Authorization", learnerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access", is("METADATA_ONLY")));

        assertEquals(0, activeConnectionsDuringCall.get(),
                "No Hikari DB connection should be held while waiting on Membership HTTP");
    }

    private enum MembershipFailure { SERVER_ERROR, NOT_FOUND, MALFORMED_BODY, TIMEOUT }

    @ParameterizedTest
    @EnumSource(MembershipFailure.class)
    void membershipUnavailableFailsClosedForQuizAndMedia(MembershipFailure failure) throws Exception {
        String learnerJwt = bearer(learnerId, "LEARNER", List.of());
        String audio = registerProAudio();
        switch (failure) {
            case SERVER_ERROR -> membershipStatus.set(500);
            case NOT_FOUND -> membershipStatus.set(404);
            case MALFORMED_BODY -> membershipBody.set("{broken-json");
            case TIMEOUT -> onMembershipRequest.set(() -> {
                try {
                    // MembershipClient allows three seconds for a response.
                    Thread.sleep(Duration.ofMillis(3500));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        var quiz = mvc.perform(get("/ms/v1/contents/quizzes/{id}", proQuizId)
                .header("Authorization", learnerJwt));
        var media = mvc.perform(get(audio).header("Authorization", learnerJwt));

        assertEquals(2, membershipCallCount.get());
        assertAll(
                () -> assertEntitlementUnavailable(quiz),
                () -> assertEntitlementUnavailable(media));
    }

    private static void assertEntitlementUnavailable(ResultActions response) throws Exception {
        response.andExpect(status().isServiceUnavailable())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"code":"ENTITLEMENT_UNAVAILABLE","message":"Entitlement service temporarily unavailable"}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void membershipDowngradeTakesEffectOnNextRequestWithoutLongCache() throws Exception {
        String learnerJwt = bearer(learnerId, "LEARNER", List.of());

        membershipBody.set("{\"planCode\":\"PRO\"}");
        mvc.perform(get("/ms/v1/contents/quizzes/{id}", proQuizId)
                        .header("Authorization", learnerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access", is("FULL")));

        membershipBody.set("{\"planCode\":\"FREE\"}");
        mvc.perform(get("/ms/v1/contents/quizzes/{id}", proQuizId)
                        .header("Authorization", learnerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access", is("METADATA_ONLY")))
                .andExpect(jsonPath("$.accessReason", is("PREMIUM_REQUIRED")));
    }

    @Test
    void draftQuizReturns404OnPublicEndpoint() throws Exception {
        mvc.perform(get("/ms/v1/contents/quizzes/{id}", draftQuizId))
                .andExpect(status().isNotFound());
    }

    @Test
    void auditOtherProPathsCatalogAdminInternalAndM2Entitlement() throws Exception {
        String learnerJwt = bearer(learnerId, "LEARNER", List.of());
        String otherTeacherJwt = bearer(UUID.randomUUID(), "TEACHER", List.of("content:write"));

        // Catalog has no questions
        mvc.perform(get("/ms/v1/contents/quizzes"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("PRO_SECRET_PROMPT"))));

        // Draft endpoint returns 404 for non-owner
        mvc.perform(get("/ms/v1/contents/quizzes/{id}/draft", proQuizId)
                        .header("Authorization", otherTeacherJwt))
                .andExpect(status().isNotFound());

        // Admin endpoint forbidden for learner
        mvc.perform(get("/ms/v1/contents/quizzes/admin/{id}", proQuizId)
                        .header("Authorization", learnerJwt))
                .andExpect(status().isForbidden());

        // Internal snapshot requires valid X-Service-Key
        mvc.perform(get("/ms/v1/contents/quizzes/internal/{id}/snapshot", proQuizId)
                        .header("X-Service-Key", "wrong-key"))
                .andExpect(status().isForbidden());

        String audio = registerProAudio();
        mvc.perform(get(audio)).andExpect(status().isUnauthorized());

        membershipBody.set("{\"planCode\":\"PRO\"}");
        mvc.perform(get(audio).header("Authorization", learnerJwt))
                .andExpect(status().isOk());
        mvc.perform(get(audio.replace(proQuestionId.toString(), UUID.randomUUID().toString()))
                        .header("Authorization", learnerJwt))
                .andExpect(status().isNotFound());

        membershipBody.set("{\"planCode\":\"FREE\"}");
        mvc.perform(get(audio).header("Authorization", learnerJwt))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("PREMIUM_REQUIRED")));

        membershipStatus.set(500);
        mvc.perform(head(audio).header("Authorization", learnerJwt))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(""));
    }

    private String registerProAudio() throws IOException {
        Path audioFile = tempMediaDir.resolve("pro-audio.mp3");
        Files.writeString(audioFile, "fake-mp3-bytes");
        UUID mediaId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO quiz_media (media_id, file_name, uploader_user_id, kind, declared_mime, verified_mime, size_bytes, sha256, status, legacy, verified_at) "
                        + "VALUES (?, 'pro-audio.mp3', ?, 'AUDIO', 'audio/mpeg', 'audio/mpeg', 14, ?, 'READY', false, NOW())",
                mediaId, ownerId, "a".repeat(64));
        jdbc.update(
                "INSERT INTO quiz_media_links (link_id, media_id, quiz_id, question_id, role) VALUES (?, ?, ?, ?, 'AUDIO')",
                UUID.randomUUID(), mediaId, proQuizId, proQuestionId);

        return "/ms/v1/contents/quizzes/" + proQuizId + "/questions/" + proQuestionId + "/media/audio";
    }

    private String bearer(UUID userId, String role, List<String> permissions) {
        return "Bearer " + tokens.issue(userId, role);
    }

    private UUID insertQuiz(UUID owner, String title, int part, boolean premium, boolean published) {
        Quiz q = new Quiz(owner, title, part, premium, published);
        quizRepo.save(q);
        return q.quizId;
    }

    private UUID insertQuestion(UUID quizId, String prompt, String correctChoice, String explanation,
                                String audioUrl, String imageUrl) {
        QuizQuestion q = new QuizQuestion(
                quizId, 1, prompt, "Opt A", "Opt B", "Opt C", "Opt D",
                correctChoice, explanation, null, audioUrl, imageUrl, null);
        questionRepo.save(q);
        return q.questionId;
    }
}
