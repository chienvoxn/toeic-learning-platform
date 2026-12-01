package com.toeic.interaction.listening;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sun.net.httpserver.HttpServer;
import com.toeic.interaction.adapters.security.IdentityClient;
import com.toeic.interaction.adapters.security.TokenService;
import com.toeic.interaction.listening.adapters.ContentAccessClient;
import com.toeic.interaction.listening.core.ListeningProgress;
import com.toeic.interaction.listening.core.ListeningService;
import com.toeic.interaction.listening.data.JdbcListeningNoteRepository;
import com.toeic.interaction.listening.data.JdbcListeningProgressRepository;
import com.toeic.interaction.listening.entrypoints.ListeningController;
import com.toeic.interaction.listening.entrypoints.ListeningErrors;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class InteractionListeningDatabaseIntegrationTest {
    private static final String BASE = ListeningController.BASE;
    private static final String JWT_SECRET = "test-jwt-secret-key-at-least-32-chars-long-01";
    private static final String INTERNAL_KEY = "test-internal-service-key-secret-value-02";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID USER_A = UUID.randomUUID();
    private static final UUID USER_B = UUID.randomUUID();

    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static String schema;

    private HttpServer contentServer;
    private final Map<String, Boolean> accessMatrix = new ConcurrentHashMap<>();
    private final AtomicInteger contentStatus = new AtomicInteger(200);
    private final AtomicInteger contentCalls = new AtomicInteger();

    private MutableClock clock;
    private TokenService tokens;
    private ListeningService service;
    private MockMvc mvc;
    private String jwtA;
    private String jwtB;

    @BeforeAll
    static void migrate() {
        String url = System.getenv("TOEIC_INTERACTION_TEST_DB_URL");
        String user = System.getenv("TOEIC_INTERACTION_TEST_DB_USER");
        String password = System.getenv("TOEIC_INTERACTION_TEST_DB_PASSWORD");
        boolean configured = url != null && !url.isBlank()
                && user != null && !user.isBlank()
                && password != null;
        if (Boolean.parseBoolean(System.getenv("LISTENING_REQUIRE_DB_TESTS"))) {
            assertThat(configured).as("Listening requires all TOEIC_INTERACTION_TEST_DB_* variables").isTrue();
        } else {
            assumeTrue(configured, "PostgreSQL fixture is not configured");
        }
        schema = "listening_interaction_" + UUID.randomUUID().toString().replace("-", "");
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();
        dataSource = new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(dataSource);
    }

    @AfterAll
    static void removeFixtureSchema() {
        if (jdbc != null) {
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        jdbc.execute("TRUNCATE listening_progress, listening_notes");
        accessMatrix.clear();
        contentStatus.set(200);
        contentCalls.set(0);

        contentServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        contentServer.createContext("/", exchange -> {
            contentCalls.incrementAndGet();
            if (!INTERNAL_KEY.equals(exchange.getRequestHeaders().getFirst("X-Service-Key"))) {
                sendJson(exchange, 403, "{\"code\":\"FORBIDDEN\"}");
                return;
            }
            if (contentStatus.get() != 200) {
                sendJson(exchange, contentStatus.get(), "{\"code\":\"ERROR\"}");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getRawQuery();
            String lessonId = path.replace("/ms/v1/contents/listening/internal/lessons/", "").replace("/access", "");
            String userId = query != null && query.startsWith("userId=") ? query.substring("userId=".length()) : "";
            boolean accessible = accessMatrix.getOrDefault(lessonId + ":" + userId, false);
            sendJson(exchange, 200, "{\"accessible\":" + accessible + ",\"scope\":\"PRIVATE\",\"status\":\"PUBLISHED\"}");
        });
        contentServer.start();

        clock = new MutableClock(Instant.parse("2026-11-30T10:00:00Z"));
        tokens = new TokenService(JWT_SECRET, JSON);
        jwtA = "Bearer " + tokens.issue(USER_A, "LEARNER");
        jwtB = "Bearer " + tokens.issue(USER_B, "LEARNER");

        var progressRepo = new JdbcListeningProgressRepository(jdbc);
        var noteRepo = new JdbcListeningNoteRepository(jdbc);
        var accessClient = new ContentAccessClient(
                JSON,
                "http://127.0.0.1:" + contentServer.getAddress().getPort(),
                INTERNAL_KEY,
                Duration.ofSeconds(2),
                Duration.ofSeconds(3));
        service = new ListeningService(progressRepo, noteRepo, accessClient, clock);
        var controller = new ListeningController(new IdentityClient(tokens), service);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ListeningErrors(), new ListeningErrors.Routing())
                .build();
    }

    @AfterEach
    void tearDown() {
        if (contentServer != null) {
            contentServer.stop(0);
        }
    }

    @Test
    void returnsSanitizedJsonForListeningRoutingErrors() throws Exception {
        MvcResult wrongMethod = mvc.perform(post(BASE + "/progress/me").header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists(HttpHeaders.ALLOW))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.details").hasJsonPath())
                .andReturn();
        assertThat(wrongMethod.getResponse().getHeader(HttpHeaders.ALLOW)).contains("GET");
        assertThat(wrongMethod.getResponse().getContentAsString())
                .doesNotContain("Exception", "org.springframework", "stackTrace");

        MvcResult missingRoute = mvc.perform(get(BASE + "/unknown").header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.details").hasJsonPath())
                .andReturn();
        assertThat(missingRoute.getResponse().getContentAsString())
                .doesNotContain("Exception", "org.springframework", "stackTrace");
    }

    @Test
    void rejectsInaccessibleLessonProgressAndNotesWith404WithoutInsertingRows() throws Exception {
        // AT-G01
        UUID lessonId = UUID.randomUUID();
        grantAccess(lessonId, USER_A);

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, jwtB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastPositionMs\":1000,\"maxPositionMs\":2000,\"playbackRate\":1.0,\"ended\":false}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mvc.perform(get(BASE + "/progress/" + lessonId).header(HttpHeaders.AUTHORIZATION, jwtB))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mvc.perform(get(BASE + "/lessons/" + lessonId + "/notes").header(HttpHeaders.AUTHORIZATION, jwtB))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mvc.perform(post(BASE + "/lessons/" + lessonId + "/notes")
                        .header(HttpHeaders.AUTHORIZATION, jwtB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"positionMs\":500,\"body\":\"hello\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM listening_progress", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM listening_notes", Integer.class)).isZero();
    }

    @Test
    void progressMaxCoversTheResumePositionOnInsertAndUpdate() throws Exception {
        UUID lessonId = UUID.randomUUID();
        grantAccess(lessonId, USER_A);

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastPositionMs\":12000,\"maxPositionMs\":1000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastPositionMs").value(12000))
                .andExpect(jsonPath("$.maxPositionMs").value(12000));

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastPositionMs\":5000,\"maxPositionMs\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastPositionMs").value(5000))
                .andExpect(jsonPath("$.maxPositionMs").value(12000));

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastPositionMs\":43200001,\"maxPositionMs\":1000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastPositionMs").value(43_200_000))
                .andExpect(jsonPath("$.maxPositionMs").value(43_200_000));
    }

    @Test
    void clampsProgressBoundsPreservesMonotonicMaxAndNeverUncompletes() throws Exception {
        // AT-G02
        UUID lessonId = UUID.randomUUID();
        grantAccess(lessonId, USER_A);

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastPositionMs\":12000,\"maxPositionMs\":15000,\"playbackRate\":1.255,\"ended\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lessonId").value(lessonId.toString()))
                .andExpect(jsonPath("$.lastPositionMs").value(12000))
                .andExpect(jsonPath("$.maxPositionMs").value(15000))
                .andExpect(jsonPath("$.playbackRate").value(1.26))
                .andExpect(jsonPath("$.completed").value(true));

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastPositionMs\":-1,\"maxPositionMs\":5000,\"playbackRate\":9,\"ended\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastPositionMs").value(0))
                .andExpect(jsonPath("$.maxPositionMs").value(15000))
                .andExpect(jsonPath("$.playbackRate").value(4.0))
                .andExpect(jsonPath("$.completed").value(true));

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastPositionMs\":999999999,\"maxPositionMs\":999999999,\"playbackRate\":0.1,\"ended\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastPositionMs").value(43_200_000))
                .andExpect(jsonPath("$.maxPositionMs").value(43_200_000))
                .andExpect(jsonPath("$.playbackRate").value(0.25))
                .andExpect(jsonPath("$.completed").value(true));

        mvc.perform(get(BASE + "/progress/" + lessonId).header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastPositionMs").value(43_200_000))
                .andExpect(jsonPath("$.completed").value(true));

        UUID missingProgressLesson = UUID.randomUUID();
        grantAccess(missingProgressLesson, USER_A);
        mvc.perform(get(BASE + "/progress/" + missingProgressLesson).header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void returns503DependencyUnavailableWhenContentFails() throws Exception {
        // AT-G03
        UUID lessonId = UUID.randomUUID();
        contentStatus.set(500);

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastPositionMs\":1000,\"maxPositionMs\":1000,\"playbackRate\":1.0,\"ended\":false}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));

        mvc.perform(get(BASE + "/progress/" + lessonId).header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));

        mvc.perform(get(BASE + "/lessons/" + lessonId + "/notes").header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));

        mvc.perform(post(BASE + "/lessons/" + lessonId + "/notes")
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"note\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
    }

    @Test
    void isolatesNotesAcrossUsersAndReturns404ForOtherUsersNotes() throws Exception {
        // AT-G04
        UUID lessonId = UUID.randomUUID();
        grantAccess(lessonId, USER_A);
        grantAccess(lessonId, USER_B);

        MvcResult created = mvc.perform(post(BASE + "/lessons/" + lessonId + "/notes")
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"positionMs\":1200,\"body\":\"User A private note\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String noteId = json(created).path("noteId").asText();

        mvc.perform(get(BASE + "/lessons/" + lessonId + "/notes").header(HttpHeaders.AUTHORIZATION, jwtB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mvc.perform(put(BASE + "/notes/" + noteId)
                        .header(HttpHeaders.AUTHORIZATION, jwtB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"positionMs\":100,\"body\":\"tampered\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mvc.perform(delete(BASE + "/notes/" + noteId).header(HttpHeaders.AUTHORIZATION, jwtB))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        assertThat(jdbc.queryForObject("SELECT body FROM listening_notes WHERE note_id = ?", String.class,
                UUID.fromString(noteId))).isEqualTo("User A private note");
    }

    @Test
    void enforcesPerLessonAndPerUserNoteLimitsWith409LimitReached() throws Exception {
        // AT-G05
        UUID lesson1 = UUID.randomUUID();
        UUID lesson2 = UUID.randomUUID();
        grantAccess(lesson1, USER_A);
        grantAccess(lesson2, USER_A);

        insertBulkNotes(USER_A, lesson1, 199);

        mvc.perform(post(BASE + "/lessons/" + lesson1 + "/notes")
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"200th note\"}"))
                .andExpect(status().isCreated());

        mvc.perform(post(BASE + "/lessons/" + lesson1 + "/notes")
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"201st note\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LIMIT_REACHED"));

        insertBulkNotes(USER_A, UUID.randomUUID(), 1800);

        mvc.perform(post(BASE + "/lessons/" + lesson2 + "/notes")
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"2001st total note\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LIMIT_REACHED"));
    }

    @Test
    void ignoresUserIdInBodyAndQueryAndAlwaysUsesJwtSubject() throws Exception {
        // AT-G06
        UUID lessonId = UUID.randomUUID();
        grantAccess(lessonId, USER_A);
        grantAccess(lessonId, USER_B);

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .queryParam("userId", USER_B.toString())
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + USER_B + "\",\"lastPositionMs\":3000,\"maxPositionMs\":4000,\"playbackRate\":1.5,\"ended\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastPositionMs").value(3000));

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM listening_progress WHERE user_id = ? AND lesson_id = ?",
                Integer.class, USER_A, lessonId)).isOne();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM listening_progress WHERE user_id = ? AND lesson_id = ?",
                Integer.class, USER_B, lessonId)).isZero();

        mvc.perform(get(BASE + "/progress/" + lessonId).header(HttpHeaders.AUTHORIZATION, jwtB))
                .andExpect(status().isNotFound());
    }

    @Test
    void concurrentUpsertsProduceSingleRowWithHighestMaxAndCompleted() throws Exception {
        UUID lessonId = UUID.randomUUID();
        grantAccess(lessonId, USER_A);
        var barrier = new CyclicBarrier(2);

        Callable<ListeningProgress> call1 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return service.upsertProgress(USER_A, lessonId,
                    BigDecimal.valueOf(1000), BigDecimal.valueOf(25000), BigDecimal.ONE, false);
        };
        Callable<ListeningProgress> call2 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return service.upsertProgress(USER_A, lessonId,
                    BigDecimal.valueOf(5000), BigDecimal.valueOf(8000), new BigDecimal("1.50"), true);
        };

        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = pool.invokeAll(List.of(call1, call2), 15, TimeUnit.SECONDS);
            for (var result : results) {
                assertThat(result.get()).isNotNull();
            }
        }

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM listening_progress WHERE user_id = ? AND lesson_id = ?",
                Integer.class, USER_A, lessonId)).isOne();
        assertThat(jdbc.queryForObject(
                "SELECT max_position_ms FROM listening_progress WHERE user_id = ? AND lesson_id = ?",
                Integer.class, USER_A, lessonId)).isEqualTo(25000);
        assertThat(jdbc.queryForObject(
                "SELECT completed FROM listening_progress WHERE user_id = ? AND lesson_id = ?",
                Boolean.class, USER_A, lessonId)).isTrue();
    }

    @Test
    void handlesNoteOrderingOptimisticLockingAndOwnEditDeleteWithoutCallingContent() throws Exception {
        UUID lessonId = UUID.randomUUID();
        grantAccess(lessonId, USER_A);

        MvcResult first = mvc.perform(post(BASE + "/lessons/" + lessonId + "/notes")
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"positionMs\":1500,\"body\":\"  first note  \"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.body").value("first note"))
                .andExpect(jsonPath("$.version").value(0))
                .andReturn();
        String noteId1 = json(first).path("noteId").asText();

        clock.advance(Duration.ofSeconds(10));
        MvcResult second = mvc.perform(post(BASE + "/lessons/" + lessonId + "/notes")
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"second note\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String noteId2 = json(second).path("noteId").asText();

        mvc.perform(get(BASE + "/lessons/" + lessonId + "/notes").header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].noteId").value(noteId1))
                .andExpect(jsonPath("$[1].noteId").value(noteId2));

        mvc.perform(put(BASE + "/notes/" + noteId1)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":99,\"positionMs\":2000,\"body\":\"stale\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));

        contentStatus.set(500);
        contentCalls.set(0);

        mvc.perform(put(BASE + "/notes/" + noteId1)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"positionMs\":2500,\"body\":\"updated note\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.positionMs").value(2500))
                .andExpect(jsonPath("$.body").value("updated note"));

        mvc.perform(delete(BASE + "/notes/" + noteId1).header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isNoContent());
        assertThat(contentCalls.get()).isZero();

        mvc.perform(delete(BASE + "/notes/" + noteId1).header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void paginatesMyProgressWithoutCallingContentAndIsolatesByUser() throws Exception {
        for (int i = 0; i < 23; i++) {
            UUID lesson = UUID.randomUUID();
            grantAccess(lesson, USER_A);
            clock.advance(Duration.ofSeconds(1));
            service.upsertProgress(USER_A, lesson, BigDecimal.valueOf(i * 100L), BigDecimal.valueOf(i * 100L),
                    BigDecimal.ONE, false);
        }
        UUID lessonB = UUID.randomUUID();
        grantAccess(lessonB, USER_B);
        service.upsertProgress(USER_B, lessonB, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE, false);

        contentStatus.set(500);
        contentCalls.set(0);

        MvcResult page0 = mvc.perform(get(BASE + "/progress/me").queryParam("page", "0")
                        .header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(23))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.items[0].userId").doesNotExist())
                .andReturn();
        assertThat(json(page0).at("/items/0/lastPositionMs").asInt()).isEqualTo(2200);
        assertThat(json(page0).at("/items/19/lastPositionMs").asInt()).isEqualTo(300);

        mvc.perform(get(BASE + "/progress/me").queryParam("page", "1")
                        .header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(23))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.items.length()").value(3));

        assertThat(contentCalls.get()).isZero();

        mvc.perform(get(BASE + "/progress/me").queryParam("page", "-1")
                        .header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void enforcesAuthPermissionsValidationAndDoesNotLeakSecrets(CapturedOutput output) throws Exception {
        UUID lessonId = UUID.randomUUID();
        UUID noteId = UUID.randomUUID();
        grantAccess(lessonId, USER_A);
        String readOnlyJwt = "Bearer " + issueTokenWithoutInteractionWrite(USER_A);

        mvc.perform(get(BASE + "/progress/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, readOnlyJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lastPositionMs\":100}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(post(BASE + "/lessons/" + lessonId + "/notes")
                        .header(HttpHeaders.AUTHORIZATION, readOnlyJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"hi\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(put(BASE + "/notes/" + noteId)
                        .header(HttpHeaders.AUTHORIZATION, readOnlyJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"body\":\"hi\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(delete(BASE + "/notes/" + noteId)
                        .header(HttpHeaders.AUTHORIZATION, readOnlyJwt))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(get(BASE + "/progress/not-a-uuid").header(HttpHeaders.AUTHORIZATION, jwtA))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post(BASE + "/lessons/" + lessonId + "/notes")
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"positionMs\":-5,\"body\":\"SecretNoteBodyValue\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(put(BASE + "/notes/" + noteId)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"missing version\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(put(BASE + "/progress/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(output.getAll())
                .doesNotContain(INTERNAL_KEY)
                .doesNotContain(JWT_SECRET)
                .doesNotContain("SecretNoteBodyValue");
    }

    private void grantAccess(UUID lessonId, UUID userId) {
        accessMatrix.put(lessonId + ":" + userId, true);
    }

    private void insertBulkNotes(UUID userId, UUID lessonId, int count) {
        OffsetDateTime ts = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        List<Object[]> batch = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            batch.add(new Object[]{UUID.randomUUID(), userId, lessonId, i, "bulk note " + i, 0L, ts, ts});
        }
        jdbc.batchUpdate(
                "INSERT INTO listening_notes (note_id, user_id, lesson_id, position_ms, body, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                batch);
    }

    private static JsonNode json(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String issueTokenWithoutInteractionWrite(UUID userId) throws Exception {
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(JSON.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        long now = Instant.now().getEpochSecond();
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(Map.of(
                "iss", "toeic-identity",
                "aud", "toeic-services",
                "sub", userId.toString(),
                "roles", List.of("LEARNER"),
                "permissions", List.of("membership:read"),
                "iat", now,
                "exp", now + 1800)));
        String data = header + "." + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(JWT_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.US_ASCII)));
        return data + "." + sig;
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant initial) {
            this.instant = initial;
        }

        void advance(Duration delta) {
            this.instant = this.instant.plus(delta);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
