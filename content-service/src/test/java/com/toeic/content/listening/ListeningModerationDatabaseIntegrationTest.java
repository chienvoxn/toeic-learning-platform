package com.toeic.content.listening;

import static com.toeic.content.listening.ListeningTestFixtures.mp4;
import static com.toeic.content.listening.ListeningTestFixtures.signingKey;
import static com.toeic.content.listening.entrypoints.ListeningController.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.listening.adapters.DiskMediaStorage;
import com.toeic.content.listening.adapters.PlaybackToken;
import com.toeic.content.listening.core.LessonService;
import com.toeic.content.listening.core.MediaPlayback;
import com.toeic.content.listening.core.MediaQuota.Limits;
import com.toeic.content.listening.core.MediaQuota.Tier;
import com.toeic.content.listening.core.MediaService;
import com.toeic.content.listening.core.MediaSettings;
import com.toeic.content.listening.core.ModerationRepository;
import com.toeic.content.listening.core.ModerationService;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker;
import com.toeic.content.listening.data.JdbcLessonRepository;
import com.toeic.content.listening.data.JdbcMediaRepository;
import com.toeic.content.listening.data.JdbcModerationRepository;
import com.toeic.content.listening.entrypoints.AdminListeningController;
import com.toeic.content.listening.entrypoints.LessonController;
import com.toeic.content.listening.entrypoints.ListeningController;
import com.toeic.content.listening.entrypoints.ListeningErrors;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ListeningModerationDatabaseIntegrationTest {
    private static final String ADMIN = BASE + "/admin";
    private static final String LESSONS = BASE + "/lessons";
    private static final String VIDEO_ID = "aBcD_123-Xy";
    private static final String YOUTUBE_URL = "https://youtu.be/" + VIDEO_ID;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static String schema;

    @TempDir Path root;
    private final UUID owner = UUID.randomUUID();
    private final UUID learner = UUID.randomUUID();
    private final UUID admin = UUID.randomUUID();
    private final String jwtSecret = signingKey();
    private final String serviceKey = signingKey();
    private final ListeningTestFixtures.TestClock clock = new ListeningTestFixtures.TestClock();
    private String teacherJwt;
    private String learnerJwt;
    private String adminJwt;
    private JdbcModerationRepository moderationRepo;
    private MediaSettings settings;
    private DiskMediaStorage storage;
    private MockMvc mvc;

    @BeforeAll
    static void startDatabase() {
        String url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        String user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        String password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        boolean required = "true".equalsIgnoreCase(System.getenv("LISTENING_REQUIRE_DB_TESTS"));
        if (url == null || url.isBlank()) {
            if (required) {
                throw new IllegalStateException("TOEIC_CONTENT_TEST_DB_URL is required when LISTENING_REQUIRE_DB_TESTS=true");
            }
            assumeTrue(false, "TOEIC_CONTENT_TEST_DB_URL is not set");
        }
        schema = "listening_mod_it_" + UUID.randomUUID().toString().replace("-", "");
        dataSource = new DriverManagerDataSource(url, user, password);
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE SCHEMA " + schema);
        dataSource = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(dataSource);
        Flyway.configure()
                .dataSource(dataSource)
                .schemas(schema)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @AfterAll
    static void dropSchema() {
        if (jdbc != null && schema != null) {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        jdbc.execute("""
                TRUNCATE TABLE listening_moderation_log, listening_transcript_segments,
                    listening_lessons, listening_media, listening_user_usage CASCADE
                """);
        var auth = new TokenService(jwtSecret, JSON);
        teacherJwt = auth.issue(owner, "TEACHER");
        learnerJwt = learnerToken();
        adminJwt = issueWithPermissions(admin, "ADMIN",
                List.of("rbac:manage", "content:write", "assessment:submit", "interaction:write", "membership:read"));

        settings = new MediaSettings(
                new Limits(2, 1024, 2048),
                new Limits(5, 4096, 8192),
                16_384L, 0L, Duration.ofMinutes(15), Duration.ofSeconds(300),
                Duration.ofSeconds(10), Duration.ofSeconds(120), 5, 20);
        storage = new DiskMediaStorage(root);
        var mediaRepo = new JdbcMediaRepository(jdbc);
        var lessonRepo = new JdbcLessonRepository(jdbc);
        moderationRepo = new JdbcModerationRepository(jdbc);
        var txManager = new DataSourceTransactionManager(dataSource);
        var writes = new TransactionTemplate(txManager);
        var reads = new TransactionTemplate(txManager);
        reads.setReadOnly(true);
        var mediaService = new MediaService(mediaRepo, storage, lessonRepo, settings, writes, clock);
        var playbackToken = new PlaybackToken(signingKey(), JSON, clock, settings.playbackTtl());
        var playback = new MediaPlayback(mediaService, mediaRepo, lessonRepo);
        YoutubeVideoStatusChecker youtube = id -> new YoutubeVideoStatusChecker.Result(true, null);
        var lessonService = new LessonService(lessonRepo, lessonRepo, mediaRepo, mediaService, youtube, true, 50, 4, 2,
                writes, reads, clock);
        var moderationService = transactionalModeration(moderationRepo);

        mvc = MockMvcBuilders.standaloneSetup(
                        new ListeningController(auth, mediaService, playback, playbackToken, storage, settings),
                        new LessonController(auth, lessonService, playbackToken, settings, serviceKey),
                        new AdminListeningController(auth, moderationService))
                .setControllerAdvice(new ListeningErrors())
                .build();
    }

    private String issueWithPermissions(UUID userId, String role, List<String> permissions) throws Exception {
        var json = new tools.jackson.databind.ObjectMapper();
        String header = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.writeValueAsBytes(java.util.Map.of("alg", "HS256", "typ", "JWT")));
        long now = Instant.now().getEpochSecond();
        var claims = new java.util.LinkedHashMap<String, Object>();
        claims.put("iss", "toeic-identity");
        claims.put("aud", "toeic-services");
        claims.put("sub", userId.toString());
        claims.put("roles", List.of(role));
        claims.put("permissions", permissions);
        claims.put("iat", now);
        claims.put("exp", now + 1800);
        String body = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(claims));
        String data = header + "." + body;
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(jwtSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(data.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        return data + "." + sig;
    }

    @Test
    void adminWritesRejectNonAdminOwnerAndOtherRolesWithoutChangingDatabase() throws Exception {
        String lessonId = createLesson(teacherJwt, "CATALOG", "Moderation target", "YOUTUBE", null, YOUTUBE_URL);
        UUID id = UUID.fromString(lessonId);
        var initial = jdbc.queryForMap("SELECT * FROM listening_lessons WHERE lesson_id = ?", id);
        var usage = jdbc.queryForList("SELECT * FROM listening_user_usage");
        var auth = new TokenService(jwtSecret, JSON);
        for (String token : java.util.Arrays.asList(null, learnerJwt, teacherJwt, auth.issue(learner, "TEACHER"))) {
            int expected = token == null ? 401 : 403;
            var requests = List.of(
                    post(ADMIN + "/lessons/" + id + "/takedown").contentType("application/json")
                            .content("{\"version\":0,\"reasonCode\":\"ABUSE\"}"),
                    post(ADMIN + "/lessons/" + id + "/restore").contentType("application/json")
                            .content("{\"version\":0}"),
                    put(ADMIN + "/users/" + learner + "/quota").contentType("application/json")
                            .content("{\"maxVideos\":3}"));
            for (var request : requests) {
                if (token != null) {
                    request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
                }
                mvc.perform(request).andExpect(status().is(expected));
                assertThat(jdbc.queryForMap("SELECT * FROM listening_lessons WHERE lesson_id = ?", id))
                        .isEqualTo(initial);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_moderation_log", Long.class)).isZero();
                assertThat(jdbc.queryForList("SELECT * FROM listening_user_usage")).isEqualTo(usage);
            }
        }
    }

    @Test
    void adminEndpointsRequireAuthAndRbacManage() throws Exception {
        UUID anyId = UUID.randomUUID();
        for (var request : adminRequests(anyId)) {
            mvc.perform(request).andExpect(status().isUnauthorized());
        }
        for (String jwt : List.of(learnerJwt, teacherJwt)) {
            for (var request : adminRequests(anyId)) {
                mvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            }
        }
    }

    private static List<MockHttpServletRequestBuilder> adminRequests(UUID anyId) {
        return List.of(
                get(ADMIN + "/lessons"),
                post(ADMIN + "/lessons/" + anyId + "/takedown").contentType("application/json")
                        .content("{\"version\":0,\"reasonCode\":\"ABUSE\"}"),
                post(ADMIN + "/lessons/" + anyId + "/restore").contentType("application/json")
                        .content("{\"version\":0}"),
                get(ADMIN + "/users/" + anyId + "/usage"),
                put(ADMIN + "/users/" + anyId + "/quota").contentType("application/json")
                        .content("{\"maxVideos\":3}"),
                get(ADMIN + "/storage"));

    }

    @Test
    void adminListLessonsFiltersAndExcludesPlaybackAndDeleted() throws Exception {
        UUID mediaId = uploadReadyMedia(teacherJwt, Tier.TEACHER, 64);
        String uploadLesson = createLesson(teacherJwt, "CATALOG", "Upload 100%_! Lesson", "UPLOAD", mediaId, null);
        String ytDraft = createLesson(teacherJwt, "CATALOG", "YouTube Draft", "YOUTUBE", null, YOUTUBE_URL);
        String privLesson = createLesson(learnerJwt, "PRIVATE", "Private Learner", "YOUTUBE", null, YOUTUBE_URL);
        String deletedLesson = createLesson(teacherJwt, "CATALOG", "To Delete", "YOUTUBE", null, YOUTUBE_URL);
        mvc.perform(delete(LESSONS + "/" + deletedLesson).header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherJwt))
                .andExpect(status().isNoContent());

        String body = mvc.perform(get(ADMIN + "/lessons")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(3))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("playback", "storageKey", "storage_key", "mediaId", "youtubeVideoId",
                "videoId", VIDEO_ID, mediaId.toString(), "transcript");

        mvc.perform(get(ADMIN + "/lessons")
                        .param("q", "100%_!")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(uploadLesson))
                .andExpect(jsonPath("$.items[0].sizeBytes").value(64));

        mvc.perform(get(ADMIN + "/lessons")
                        .param("scope", "PRIVATE")
                        .param("ownerId", learner.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(privLesson))
                .andExpect(jsonPath("$.items[0].ownerUserId").value(learner.toString()))
                .andExpect(jsonPath("$.items[0].sizeBytes").isEmpty());

        mvc.perform(get(ADMIN + "/lessons")
                        .param("status", "DELETED")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(deletedLesson));

        mvc.perform(get(ADMIN + "/lessons")
                        .param("status", "DRAFT")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[*].id").value(containsInAnyOrder(uploadLesson, ytDraft)));
    }

    @Test
    void takedownAndRestoreLifecycleAndAuditLog() throws Exception {
        String publishedId = createLesson(teacherJwt, "CATALOG", "Published Lesson", "YOUTUBE", null, YOUTUBE_URL);
        mvc.perform(post(LESSONS + "/" + publishedId + "/publish")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherJwt)
                        .contentType("application/json").content("{\"version\":0}"))
                .andExpect(status().isOk());

        assertTakedownAndRestore(publishedId, 1, "PUBLISHED");

        mvc.perform(post(LESSONS + "/" + publishedId + "/archive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherJwt)
                        .contentType("application/json").content("{\"version\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"));
        assertTakedownAndRestore(publishedId, 4, "ARCHIVED");
    }

    @Test
    void rejectsNullBodyAndOversizedVersionWithValidationFailed() throws Exception {
        UUID anyId = UUID.randomUUID();
        mvc.perform(post(ADMIN + "/lessons/" + anyId + "/takedown")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("null"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post(ADMIN + "/lessons/" + anyId + "/restore")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("null"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post(ADMIN + "/lessons/" + anyId + "/takedown")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"version\":9223372036854775808,\"reasonCode\":\"OTHER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    private void assertTakedownAndRestore(String lessonId, long version, String restoredStatus) throws Exception {
        UUID id = UUID.fromString(lessonId);
        int previousLogCount = moderationRepo.findByLessonId(id).size();
        clock.advance(Duration.ofSeconds(1));
        mvc.perform(post(ADMIN + "/lessons/" + lessonId + "/takedown")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"version\":" + version + ",\"reasonCode\":\"COPYRIGHT\",\"note\":\"DMCA notice\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_DOWN"))
                .andExpect(jsonPath("$.version").value(version + 1));
        List<ModerationRepository.Entry> afterTakedown = moderationRepo.findByLessonId(id);
        assertThat(afterTakedown).hasSize(previousLogCount + 1);
        var takedown = afterTakedown.getFirst();
        assertThat(takedown.action()).isEqualTo(ModerationRepository.Action.TAKEDOWN);
        assertThat(takedown.actorUserId()).isEqualTo(admin);
        assertThat(takedown.targetUserId()).isEqualTo(owner);
        assertThat(takedown.reasonCode()).isEqualTo(ModerationRepository.ReasonCode.COPYRIGHT);
        assertThat(takedown.note()).isEqualTo("DMCA notice");

        clock.advance(Duration.ofSeconds(1));
        mvc.perform(post(ADMIN + "/lessons/" + lessonId + "/restore")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"version\":" + (version + 1) + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(restoredStatus))
                .andExpect(jsonPath("$.version").value(version + 2));

        List<ModerationRepository.Entry> logs = moderationRepo.findByLessonId(id);
        assertThat(logs).hasSize(previousLogCount + 2);
        assertThat(logs.subList(1, logs.size())).containsExactlyElementsOf(afterTakedown);
        var restore = logs.getFirst();
        assertThat(restore.action()).isEqualTo(ModerationRepository.Action.RESTORE);
        assertThat(restore.actorUserId()).isEqualTo(admin);
        assertThat(restore.targetUserId()).isEqualTo(owner);
        assertThat(restore.reasonCode()).isNull();
        assertThat(restore.note()).isNull();
    }

    @Test
    void takedownOccAndInvalidState() throws Exception {
        String lessonId = createLesson(teacherJwt, "CATALOG", "Draft Lesson", "YOUTUBE", null, YOUTUBE_URL);
        UUID id = UUID.fromString(lessonId);

        mvc.perform(post(ADMIN + "/lessons/" + UUID.randomUUID() + "/takedown")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"version\":0,\"reasonCode\":\"ABUSE\"}"))
                .andExpect(status().isNotFound());

        mvc.perform(post(ADMIN + "/lessons/" + lessonId + "/restore")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json").content("{\"version\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));

        mvc.perform(post(ADMIN + "/lessons/" + lessonId + "/takedown")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"version\":99,\"reasonCode\":\"ABUSE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
        assertThat(moderationRepo.findByLessonId(id)).isEmpty();

        mvc.perform(post(ADMIN + "/lessons/" + lessonId + "/takedown")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"version\":0,\"reasonCode\":\"ILLEGAL\"}"))
                .andExpect(status().isOk());

        mvc.perform(post(ADMIN + "/lessons/" + lessonId + "/restore")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json").content("{\"version\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
        mvc.perform(post(ADMIN + "/lessons/" + lessonId + "/takedown")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"version\":1,\"reasonCode\":\"OTHER\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));
        assertThat(moderationRepo.findByLessonId(id)).singleElement()
                .satisfies(entry -> assertThat(entry.reasonCode()).isEqualTo(ModerationRepository.ReasonCode.ILLEGAL));
    }

    @Test
    void takedownPrivateAndDraftLessons() throws Exception {
        String draftId = createLesson(teacherJwt, "CATALOG", "Draft", "YOUTUBE", null, YOUTUBE_URL);
        String privateId = createLesson(learnerJwt, "PRIVATE", "Private", "YOUTUBE", null, YOUTUBE_URL);

        mvc.perform(post(ADMIN + "/lessons/" + draftId + "/takedown")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"version\":0,\"reasonCode\":\"OTHER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_DOWN"));

        mvc.perform(post(ADMIN + "/lessons/" + privateId + "/takedown")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"version\":0,\"reasonCode\":\"ABUSE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TAKEN_DOWN"));

        mvc.perform(post(ADMIN + "/lessons/" + draftId + "/restore")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json").content("{\"version\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void takedownAndRestoreRollBackLessonAndAuditWrite() throws Exception {
        UUID id = UUID.fromString(createLesson(teacherJwt, "CATALOG", "Atomic", "YOUTUBE", null, YOUTUBE_URL));
        var failingRepo = new JdbcModerationRepository(jdbc) {
            @Override
            public void insert(Entry entry) {
                super.insert(entry);
                throw new IllegalStateException("log failure");
            }
        };
        var failingService = transactionalModeration(failingRepo);
        assertThatThrownBy(() -> failingService.takedown(admin, id, 0L, ModerationRepository.ReasonCode.ABUSE, "fail"))
                .isInstanceOf(IllegalStateException.class).hasMessage("log failure");

        assertThat(jdbc.queryForMap("SELECT status, version, status_before_takedown FROM listening_lessons WHERE lesson_id = ?", id))
                .containsEntry("status", "DRAFT").containsEntry("version", 0L).containsEntry("status_before_takedown", null);
        assertThat(moderationRepo.findByLessonId(id)).isEmpty();

        transactionalModeration(moderationRepo).takedown(admin, id, 0L, ModerationRepository.ReasonCode.ABUSE, null);
        var beforeRestore = moderationRepo.findByLessonId(id);
        assertThat(beforeRestore).hasSize(1);
        assertThatThrownBy(() -> failingService.restore(admin, id, 1L))
                .isInstanceOf(IllegalStateException.class).hasMessage("log failure");
        assertThat(jdbc.queryForMap("SELECT status, version, status_before_takedown FROM listening_lessons WHERE lesson_id = ?", id))
                .containsEntry("status", "TAKEN_DOWN").containsEntry("version", 1L).containsEntry("status_before_takedown", "DRAFT");
        assertThat(moderationRepo.findByLessonId(id)).containsExactlyElementsOf(beforeRestore);
    }

    @Test
    void takedownImpactOnPlaybackPublicCatalogInternalAccessAndOwner() throws Exception {
        UUID mediaId = uploadReadyMedia(teacherJwt, Tier.TEACHER, 64);
        String lessonId = createLesson(teacherJwt, "CATALOG", "Streamed Lesson", "UPLOAD", mediaId, null);
        mvc.perform(post(LESSONS + "/" + lessonId + "/publish")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherJwt)
                        .contentType("application/json").content("{\"version\":0}"))
                .andExpect(status().isOk());

        String streamPath = BASE + "/media/" + mediaId + "/stream";
        Cookie playbackCookie = mvc.perform(post(LESSONS + "/" + lessonId + "/playback")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + learnerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stream.url").value(streamPath))
                .andReturn().getResponse().getCookie("lmt_" + mediaId.toString().replace("-", ""));
        assertThat(playbackCookie).isNotNull();
        mvc.perform(get(streamPath).cookie(playbackCookie).header(HttpHeaders.RANGE, "bytes=0-15"))
                .andExpect(status().isPartialContent());
        mvc.perform(get(LESSONS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(lessonId))
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(get(LESSONS + "/summaries").param("ids", lessonId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + learnerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(lessonId));

        mvc.perform(post(ADMIN + "/lessons/" + lessonId + "/takedown")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"version\":1,\"reasonCode\":\"COPYRIGHT\",\"note\":\"secret note\"}"))
                .andExpect(status().isOk());

        // Public catalog & other user GET return empty / 404
        mvc.perform(get(LESSONS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(get(LESSONS + "/" + lessonId).header(HttpHeaders.AUTHORIZATION, "Bearer " + learnerJwt))
                .andExpect(status().isNotFound());
        for (String jwt : List.of(learnerJwt, teacherJwt)) {
            mvc.perform(get(LESSONS + "/summaries").param("ids", lessonId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(0));
        }

        // New playback 404 for everyone; existing cookie gets 410 on next Range
        for (String jwt : List.of(learnerJwt, teacherJwt, adminJwt)) {
            mvc.perform(post(LESSONS + "/" + lessonId + "/playback").header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(get(streamPath)
                        .cookie(playbackCookie)
                        .header(HttpHeaders.RANGE, "bytes=0-15"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("LESSON_UNAVAILABLE"));

        // Internal access returns accessible=false
        mvc.perform(get(BASE + "/internal/lessons/" + lessonId + "/access")
                        .header("X-Service-Key", serviceKey)
                        .param("userId", "not-a-uuid"))
                .andExpect(status().isBadRequest()); // invalid UUID param check sanity
        mvc.perform(get(BASE + "/internal/lessons/" + lessonId + "/access")
                        .header("X-Service-Key", serviceKey)
                        .param("userId", owner.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessible").value(false));

        // Owner sees TAKEN_DOWN in /mine (without reasonCode/note), cannot restore/publish/archive, can delete
        String mineBody = mvc.perform(get(LESSONS + "/mine").param("scope", "CATALOG")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(lessonId))
                .andExpect(jsonPath("$.items[0].status").value("TAKEN_DOWN"))
                .andExpect(jsonPath("$.items[0].reasonCode").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.items[0].note").doesNotHaveJsonPath())
                .andReturn().getResponse().getContentAsString();
        assertThat(mineBody).doesNotContain("COPYRIGHT", "secret note");

        for (String action : List.of("restore", "publish", "archive")) {
            mvc.perform(post(LESSONS + "/" + lessonId + "/" + action)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherJwt)
                            .contentType("application/json").content("{\"version\":2}"))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(put(LESSONS + "/" + lessonId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherJwt)
                        .contentType("application/json")
                        .content("{\"version\":2,\"title\":\"Updated\",\"topic\":\"TRAVEL\",\"level\":\"BEGINNER\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));

        // Media still in use before delete
        mvc.perform(delete(BASE + "/media/" + mediaId).header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherJwt))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEDIA_IN_USE"));

        mvc.perform(delete(LESSONS + "/" + lessonId).header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherJwt))
                .andExpect(status().isNoContent());
    }

    @Test
    void adminCannotPlayOthersPrivateLesson() throws Exception {
        UUID mediaId = uploadReadyMedia(learnerJwt, Tier.LEARNER, 64);
        String privateId = createLesson(learnerJwt, "PRIVATE", "Learner Private", "UPLOAD", mediaId, null);

        String body = mvc.perform(get(ADMIN + "/lessons").param("scope", "PRIVATE")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(privateId))
                .andExpect(jsonPath("$.items[0].ownerUserId").value(learner.toString()))
                .andExpect(jsonPath("$.items[0].title").value("Learner Private"))
                .andExpect(jsonPath("$.items[0].sizeBytes").value(64))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("playback", "storageKey", "storage_key", "mediaId", mediaId.toString(), "transcript");
        mvc.perform(post(LESSONS + "/" + privateId + "/playback")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + learnerJwt))
                .andExpect(status().isOk());
        mvc.perform(post(LESSONS + "/" + privateId + "/playback")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isNotFound());
    }

    @Test
    void quotaGetPutClearAbsentOutOfRangeAndEnforcedOnUpload() throws Exception {
        // Uninitialized user: usage 0, overrides null
        mvc.perform(get(ADMIN + "/users/" + learner + "/usage")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usage.videoCount").value(0))
                .andExpect(jsonPath("$.usage.usedBytes").value(0))
                .andExpect(jsonPath("$.overrides.maxVideos").isEmpty());

        // Upload 1 media so usage becomes 1 video, 64 bytes
        uploadReadyMedia(learnerJwt, Tier.LEARNER, 64);

        // Set maxVideos=1, maxFileBytes=500; leave maxTotalBytes absent
        mvc.perform(put(ADMIN + "/users/" + learner + "/quota")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"maxVideos\":1,\"maxFileBytes\":500}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usage.videoCount").value(1))
                .andExpect(jsonPath("$.usage.usedBytes").value(64))
                .andExpect(jsonPath("$.overrides.maxVideos").value(1))
                .andExpect(jsonPath("$.overrides.maxFileBytes").value(500))
                .andExpect(jsonPath("$.overrides.maxTotalBytes").hasJsonPath())
                .andExpect(jsonPath("$.overrides.maxTotalBytes").isEmpty())
                .andExpect(jsonPath("$.effectiveLimits.LEARNER.maxVideos").value(1))
                .andExpect(jsonPath("$.effectiveLimits.LEARNER.maxFileBytes").value(500))
                .andExpect(jsonPath("$.effectiveLimits.TEACHER.maxVideos").value(1))
                .andExpect(jsonPath("$.effectiveLimits.TEACHER.maxFileBytes").value(500));

        // Next upload blocked by overridden maxVideos=1
        mvc.perform(post(BASE + "/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + learnerJwt)
                        .contentType("application/json")
                        .content("{\"fileName\":\"a.mp4\",\"sizeBytes\":64,\"contentType\":\"video/mp4\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("QUOTA_EXCEEDED"));

        // Clear maxVideos with explicit null, keep maxFileBytes
        mvc.perform(put(ADMIN + "/users/" + learner + "/quota")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"maxVideos\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usage.videoCount").value(1))
                .andExpect(jsonPath("$.usage.usedBytes").value(64))
                .andExpect(jsonPath("$.overrides.maxVideos").hasJsonPath())
                .andExpect(jsonPath("$.overrides.maxVideos").isEmpty())
                .andExpect(jsonPath("$.overrides.maxFileBytes").value(500))
                .andExpect(jsonPath("$.effectiveLimits.LEARNER.maxVideos").value(2))
                .andExpect(jsonPath("$.effectiveLimits.TEACHER.maxVideos").value(5));

        // Out of range -> 400
        mvc.perform(put(ADMIN + "/users/" + learner + "/quota")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType("application/json")
                        .content("{\"maxVideos\":10001}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(moderationRepo.findByTargetUserId(learner)).hasSize(2);
    }

    @Test
    void storageEndpointReturnsAllocatedCapAndDiskFree() throws Exception {
        uploadReadyMedia(teacherJwt, Tier.TEACHER, 128);
        mvc.perform(get(ADMIN + "/storage")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usedBytes").value(128))
                .andExpect(jsonPath("$.capBytes").value(16_384))
                .andExpect(jsonPath("$.diskFreeBytes").isNumber())
                .andExpect(jsonPath("$.diskFreeBytes").value(greaterThanOrEqualTo(0L), Long.class));
    }

    private ModerationService transactionalModeration(ModerationRepository repository) {
        var service = new ModerationService(new JdbcLessonRepository(jdbc), new JdbcMediaRepository(jdbc),
                repository, storage, settings, clock);
        var transaction = new TransactionInterceptor();
        transaction.setTransactionManager(new DataSourceTransactionManager(dataSource));
        transaction.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(service);
        proxy.addAdvice(transaction);
        return (ModerationService) proxy.getProxy();
    }

    private String learnerToken() throws Exception {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        long now = Instant.now().getEpochSecond();
        String header = encoder.encodeToString(JSON.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        String claims = encoder.encodeToString(JSON.writeValueAsBytes(Map.of("iss", "toeic-identity",
                "aud", "toeic-services", "sub", learner.toString(), "roles", List.of("LEARNER"),
                "permissions", List.of("listening:private:write"), "iat", now, "exp", now + 1800)));
        String unsigned = header + "." + claims;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(jwtSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return unsigned + "." + encoder.encodeToString(mac.doFinal(unsigned.getBytes(StandardCharsets.US_ASCII)));
    }

    private UUID uploadReadyMedia(String jwt, Tier tier, int size) throws Exception {
        byte[] bytes = mp4(size);
        String body = mvc.perform(post(BASE + "/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                        .contentType("application/json")
                        .content("{\"fileName\":\"lesson.mp4\",\"sizeBytes\":" + bytes.length + ",\"contentType\":\"video/mp4\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.quota.tier").value(tier.name()))
                .andReturn().getResponse().getContentAsString();
        UUID mediaId = UUID.fromString(JSON.readTree(body).get("mediaId").asText());
        mvc.perform(put(BASE + "/media/uploads/" + mediaId + "/content")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                        .contentType("video/mp4")
                        .content(bytes))
                .andExpect(status().isOk());
        return mediaId;
    }

    private String createLesson(String jwt, String scope, String title, String sourceType,
                                UUID mediaId, String youtubeUrl) throws Exception {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("scope", scope);
        payload.put("title", title);
        if ("CATALOG".equals(scope)) {
            payload.put("topic", "TRAVEL");
            payload.put("level", "BEGINNER");
        }
        payload.put("sourceType", sourceType);
        if (mediaId != null) {
            payload.put("mediaId", mediaId.toString());
        }
        if (youtubeUrl != null) {
            payload.put("youtubeUrl", youtubeUrl);
        }
        payload.put("rightsConfirmed", true);
        ResultActions res = mvc.perform(post(LESSONS)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                        .contentType("application/json")
                        .content(JSON.writeValueAsString(payload)))
                .andExpect(status().isCreated());
        JsonNode node = JSON.readTree(res.andReturn().getResponse().getContentAsString());
        return node.get("id").asText();
    }
}
