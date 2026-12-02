package com.toeic.content.listening;

import static com.toeic.content.listening.ListeningTestFixtures.mp4;
import static com.toeic.content.listening.ListeningTestFixtures.signingKey;
import static com.toeic.content.listening.entrypoints.ListeningController.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.listening.adapters.DiskMediaStorage;
import com.toeic.content.listening.adapters.PlaybackToken;
import com.toeic.content.listening.core.LessonService;
import com.toeic.content.listening.core.MediaPlayback;
import com.toeic.content.listening.core.MediaQuota.Limits;
import com.toeic.content.listening.core.MediaQuota.Tier;
import com.toeic.content.listening.core.MediaService;
import com.toeic.content.listening.core.MediaSettings;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker;
import com.toeic.content.listening.data.JdbcLessonRepository;
import com.toeic.content.listening.data.JdbcMediaRepository;
import com.toeic.content.listening.entrypoints.LessonController;
import com.toeic.content.listening.entrypoints.ListeningController;
import com.toeic.content.listening.entrypoints.ListeningErrors;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ListeningLessonDatabaseIntegrationTest {
    private static final String LESSONS = BASE + "/lessons";
    private static final String VIDEO_ID = "aBcD_123-Xy";
    private static final String ORIGINAL_URL = "https://youtu.be/" + VIDEO_ID + "?t=9";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static String schema;

    @TempDir Path root;
    private final UUID owner = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final String serviceKey = signingKey();
    private final String jwtSecret = signingKey();
    private final ListeningTestFixtures.TestClock clock = new ListeningTestFixtures.TestClock();
    private final AtomicInteger youtubeChecks = new AtomicInteger();
    private MediaService media;
    private PlaybackToken tokens;
    private TokenService auth;
    private MockMvc mvc;
    private String ownerJwt;
    private String otherJwt;
    private String adminJwt;

    @BeforeAll
    static void migrate() {
        String url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        String user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        String password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        boolean configured = url != null && !url.isBlank() && user != null && !user.isBlank() && password != null;
        if (Boolean.parseBoolean(System.getenv("LISTENING_REQUIRE_DB_TESTS"))) {
            assertThat(configured).as("Listening requires all TOEIC_CONTENT_TEST_DB_* variables").isTrue();
        } else {
            assumeTrue(configured, "PostgreSQL fixture is not configured");
        }
        assertThat(url).as("Use a loopback PostgreSQL phase3b_* test database")
                .matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
        schema = "listening_lessons_" + UUID.randomUUID().toString().replace("-", "");
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();
        dataSource = new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(dataSource);
    }

    @AfterAll
    static void dropFixtureSchema() {
        if (jdbc != null) {
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @BeforeEach
    void setup() throws Exception {
        jdbc.execute("TRUNCATE listening_exercise_questions, listening_transcript_segments, listening_lessons, listening_media, listening_user_usage");
        auth = new TokenService(jwtSecret, JSON);
        ownerJwt = learner(owner, List.of("listening:private:write"));
        otherJwt = learner(other, List.of("listening:private:write"));
        adminJwt = "Bearer " + auth.issue(other, "ADMIN");
        configure(false, 50);
    }

    private void configure(boolean youtubeEnabled, int maxLessons) throws Exception {
        var settings = new MediaSettings(new Limits(3, 1024, 3072), new Limits(20, 1024, 20480),
                1_048_576, 0, Duration.ofMinutes(30), Duration.ofMinutes(5), Duration.ofSeconds(10),
                Duration.ofSeconds(120), 5, 20);
        var store = new DiskMediaStorage(root);
        var mediaRepository = new JdbcMediaRepository(jdbc);
        var lessons = new JdbcLessonRepository(jdbc);
        var manager = new DataSourceTransactionManager(dataSource);
        var writes = new TransactionTemplate(manager);
        var reads = new TransactionTemplate(manager);
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        media = new MediaService(mediaRepository, store, lessons, settings, writes, clock);
        var mediaPlayback = new MediaPlayback(media, mediaRepository, lessons);
        tokens = new PlaybackToken(signingKey(), JSON, clock, settings.playbackTtl());
        YoutubeVideoStatusChecker checker = id -> {
            assertThat(id).isEqualTo(VIDEO_ID);
            return youtubeChecks.incrementAndGet() == 1 ? new YoutubeVideoStatusChecker.Result(true, null)
                    : YoutubeVideoStatusChecker.Result.denied(YoutubeVideoStatusChecker.Reason.MADE_FOR_KIDS);
        };
        var service = new LessonService(lessons, lessons, mediaRepository, media, checker,
                youtubeEnabled, maxLessons, 200, 20, writes, reads, clock);
        mvc = MockMvcBuilders.standaloneSetup(new LessonController(auth, service, tokens, settings, serviceKey),
                new ListeningController(auth, media, mediaPlayback, tokens, store, settings))
                .setControllerAdvice(new ListeningErrors()).build();
    }

    @Test
    void privateLessonCreationAndPlaybackFollowOwnerRoleMatrix() throws Exception {
        UUID mediaId = ready(owner);
        mvc.perform(post(LESSONS).contentType("application/json").content(uploadBody(mediaId, true, "PRIVATE")))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_lessons", Long.class)).isZero();
        for (String role : List.of("LEARNER", "TEACHER", "ADMIN")) {
            UUID creator = UUID.randomUUID();
            String creatorToken = role.equals("LEARNER")
                    ? learner(creator, List.of("listening:private:write")) : "Bearer " + auth.issue(creator, role);
            UUID id = create(ready(creator), creatorToken);
            String route = LESSONS + "/" + id;
            mvc.perform(get(route)).andExpect(status().isUnauthorized());
            mvc.perform(post(route + "/playback")).andExpect(status().isUnauthorized());
            mvc.perform(get(route).header(HttpHeaders.AUTHORIZATION, creatorToken)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.isOwner").value(true));
            mvc.perform(post(route + "/playback").header(HttpHeaders.AUTHORIZATION, creatorToken))
                    .andExpect(status().isOk()).andExpect(header().exists(HttpHeaders.SET_COOKIE));
            for (String foreignRole : List.of("LEARNER", "TEACHER", "ADMIN")) {
                String token = "Bearer " + auth.issue(other, foreignRole);
                mvc.perform(get(route).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isNotFound());
                mvc.perform(post(route + "/playback").header(HttpHeaders.AUTHORIZATION, token))
                        .andExpect(status().isNotFound()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
            }
        }
    }

    @Test
    void createsPublishedPrivateLessonAndPaginatesOwnerList() throws Exception {
        // AT-L01
        UUID mediaId = ready(owner);
        var request = body(post(LESSONS), ownerJwt, uploadBody(mediaId, true, "PRIVATE"));
        JsonNode created = response(mvc.perform(request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.isOwner").value(true))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.source.media.mediaId").value(mediaId.toString()))
                .andExpect(jsonPath("$.source.media.sizeBytes").value(32))
                .andExpect(jsonPath("$.source.media.faststart").value(true))
                .andExpect(jsonPath("$.transcript.available").value(false))
                .andExpect(jsonPath("$.ownerUserId").doesNotExist())
                .andExpect(jsonPath("$.source.media.storageKey").doesNotExist())
                .andReturn().getResponse().getContentAsString());
        UUID id = UUID.fromString(created.path("id").asText());
        mvc.perform(get(LESSONS + "/mine").param("scope", "PRIVATE").param("status", "PUBLISHED")
                        .header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(id.toString()))
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.size").value(20));
        mvc.perform(get(LESSONS + "/mine").param("page", "1").header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void rejectsForeignUnreadyAndAlreadyAttachedMedia() throws Exception {
        // AT-L02, AT-L03
        UUID foreign = ready(other);
        mvc.perform(body(post(LESSONS), ownerJwt, uploadBody(foreign, true, "PRIVATE")))
                .andExpect(status().isNotFound());
        UUID reserved = reserve(owner);
        mvc.perform(body(post(LESSONS), ownerJwt, uploadBody(reserved, true, "PRIVATE")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEDIA_NOT_READY"));
        UUID mediaId = ready(owner);
        create(mediaId, ownerJwt);
        mvc.perform(body(post(LESSONS), ownerJwt, uploadBody(mediaId, true, "PRIVATE")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEDIA_ALREADY_ATTACHED"));
    }

    @Test
    void requiresRightsAndRejectsCatalogWithoutContentWrite() throws Exception {
        // AT-L04 and AT-A02
        UUID mediaId = ready(owner);
        mvc.perform(body(post(LESSONS), ownerJwt, uploadBody(mediaId, false, "PRIVATE")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.field").value("rightsConfirmed"));
        mvc.perform(body(post(LESSONS), ownerJwt, uploadBody(mediaId, true, "PRIVATE").replace("true", "\"true\"")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.field").value("rightsConfirmed"));
        mvc.perform(body(post(LESSONS), ownerJwt, uploadBody(mediaId, true, "CATALOG")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void requiresPermissionForCreationButUsesJwtOwnershipForExistingLessons() throws Exception {
        // AT-A01 Content permission and AT-G06 equivalent ownership check
        UUID mediaId = ready(owner);
        String oldJwt = learner(owner, List.of());
        mvc.perform(body(post(LESSONS), oldJwt, uploadBody(mediaId, true, "PRIVATE")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post(LESSONS).contentType("application/json").content(uploadBody(mediaId, true, "PRIVATE")))
                .andExpect(status().isUnauthorized());
        UUID id = create(mediaId, ownerJwt);
        mvc.perform(get(LESSONS + "/" + id).param("userId", owner.toString()).header(HttpHeaders.AUTHORIZATION, otherJwt))
                .andExpect(status().isNotFound());
        mvc.perform(get(LESSONS + "/" + id).header(HttpHeaders.AUTHORIZATION, oldJwt))
                .andExpect(status().isOk());
    }

    @Test
    void catalogWritesRequireContentPermissionAfterAuthenticationAndOwnership() throws Exception {
        String teacher = "Bearer " + auth.issue(owner, "TEACHER");
        String revoked = bearer(owner, "TEACHER", List.of("listening:private:write"));
        String foreign = bearer(other, "TEACHER", List.of());
        String creation = """
                {"scope":"CATALOG","title":"Listening","topic":"OFFICE","level":"BEGINNER",
                 "sourceType":"UPLOAD","mediaId":"%s","rightsConfirmed":true}
                """.formatted(ready(owner));
        var created = mvc.perform(body(post(LESSONS), teacher, creation))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String path = LESSONS + "/" + response(created.getContentAsString()).path("id").asText();
        String edit = """
                {"version":0,"title":"Updated","topic":"OFFICE","level":"BEGINNER"}
                """;
        String transcript = "{\"version\":0,\"segments\":[]}";
        String version = "{\"version\":0}";

        mvc.perform(put(path).contentType("application/json").content(edit))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        for (String jwt : List.of(foreign, adminJwt)) {
            mvc.perform(body(put(path), jwt, edit))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
            mvc.perform(body(put(path + "/transcript"), jwt, transcript))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
            for (String action : List.of("publish", "archive", "restore")) {
                mvc.perform(body(post(path + "/" + action), jwt, version))
                        .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
            }
        }

        mvc.perform(body(put(path), revoked, edit))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(body(put(path + "/transcript"), revoked, transcript))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(body(post(path + "/publish"), revoked, version))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, revoked))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(0));
        mvc.perform(get(path + "/transcript").header(HttpHeaders.AUTHORIZATION, revoked))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(0));

        mvc.perform(body(post(path + "/publish"), teacher, version)).andExpect(status().isOk());
        mvc.perform(body(post(path + "/archive"), revoked, "{\"version\":1}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(body(post(path + "/archive"), teacher, "{\"version\":1}")).andExpect(status().isOk());
        mvc.perform(body(post(path + "/restore"), revoked, "{\"version\":2}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(delete(path).header(HttpHeaders.AUTHORIZATION, revoked)).andExpect(status().isNoContent());
    }

    @Test
    void privateEditsAllowEitherWritePermissionAndKeepReadsAvailable() throws Exception {
        String path = LESSONS + "/" + create(ready(owner), ownerJwt);
        String readOnly = learner(owner, List.of());
        String contentWriter = bearer(owner, "TEACHER", List.of("content:write"));
        String edit = "{\"version\":0,\"title\":\"Updated\"}";

        mvc.perform(body(put(path), readOnly, edit))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(body(put(path + "/transcript"), readOnly, "{\"version\":0,\"segments\":[]}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(body(put(path), ownerJwt, edit))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        mvc.perform(body(put(path + "/transcript"), ownerJwt, "{\"version\":1,\"segments\":[]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        mvc.perform(body(put(path), contentWriter, "{\"version\":2,\"title\":\"Edited by content writer\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3));
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, readOnly))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3));
        mvc.perform(get(path + "/transcript").header(HttpHeaders.AUTHORIZATION, readOnly))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3));
    }

    @Test
    void ownerAndAdminCannotReadOrMutateAnotherUsersPrivateLesson() throws Exception {
        // AT-L08. The AT-L09 admin route is a 10C endpoint.
        UUID id = create(ready(owner), ownerJwt);
        String path = LESSONS + "/" + id;
        for (String jwt : List.of(otherJwt, adminJwt)) {
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, jwt)).andExpect(status().isNotFound());
            mvc.perform(post(path + "/playback").header(HttpHeaders.AUTHORIZATION, jwt)).andExpect(status().isNotFound());
            mvc.perform(get(path + "/transcript").header(HttpHeaders.AUTHORIZATION, jwt)).andExpect(status().isNotFound());
            mvc.perform(body(put(path), jwt, "{\"version\":0,\"title\":\"Foreign\"}")).andExpect(status().isNotFound());
            mvc.perform(delete(path).header(HttpHeaders.AUTHORIZATION, jwt)).andExpect(status().isNotFound());
            mvc.perform(get(LESSONS + "/mine").header(HttpHeaders.AUTHORIZATION, jwt))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        }
    }

    @Test
    void deletingLessonRevokesCookieErasesTranscriptAndReleasesQuotaOnce() throws Exception {
        // AT-L10
        UUID mediaId = ready(owner);
        UUID id = create(mediaId, ownerJwt);
        String path = LESSONS + "/" + id;
        mvc.perform(body(put(path + "/transcript"), ownerJwt,
                "{\"version\":0,\"segments\":[{\"startMs\":0,\"endMs\":100,\"text\":\"line\"}]}"))
                .andExpect(status().isOk());
        Cookie cookie = playback(id, mediaId);
        mvc.perform(delete(BASE + "/media/" + mediaId).header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEDIA_IN_USE"));
        mvc.perform(delete(path).header(HttpHeaders.AUTHORIZATION, ownerJwt)).andExpect(status().isNoContent());
        mvc.perform(delete(path).header(HttpHeaders.AUTHORIZATION, ownerJwt)).andExpect(status().isNotFound());
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, ownerJwt)).andExpect(status().isNotFound());
        mvc.perform(get(stream(mediaId)).cookie(cookie)).andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("LESSON_UNAVAILABLE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_transcript_segments WHERE lesson_id = ?",
                Long.class, id)).isZero();
        assertThat(media.owned(owner, mediaId).status().name()).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("SELECT video_count FROM listening_user_usage WHERE user_id = ?",
                Integer.class, owner)).isZero();
        assertThat(jdbc.queryForObject("SELECT used_bytes FROM listening_user_usage WHERE user_id = ?",
                Long.class, owner)).isZero();
    }

    @Test
    void replacesMediaAtomicallyAndRejectsStaleVersion() throws Exception {
        UUID old = ready(owner);
        UUID replacement = ready(owner);
        UUID id = create(old, ownerJwt);
        String path = LESSONS + "/" + id;
        String update = "{\"version\":0,\"title\":\"New title\",\"mediaId\":\"" + replacement + "\"}";
        mvc.perform(body(put(path), ownerJwt, update)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.source.media.mediaId").value(replacement.toString()));
        mvc.perform(body(put(path), ownerJwt, update)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
        mvc.perform(body(put(path), ownerJwt, "{\"version\":1.9,\"title\":\"Fractional version\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details.field").value("version"));
        assertThat(media.owned(owner, old).status().name()).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("SELECT video_count FROM listening_user_usage WHERE user_id = ?",
                Integer.class, owner)).isEqualTo(1);
    }

    @Test
    void rejectsInvalidTranscriptsAndPreservesPlainText() throws Exception {
        // AT-L11, AT-L12
        String path = LESSONS + "/" + create(ready(owner), ownerJwt) + "/transcript";
        String valid = "{\"startMs\":0,\"endMs\":1,\"text\":\"hello\"}";
        for (String invalid : List.of(
                String.join(",", Collections.nCopies(2001, valid)),
                "{\"startMs\":0,\"endMs\":1,\"text\":\"" + "x".repeat(501) + "\"}",
                "{\"startMs\":2,\"endMs\":2,\"text\":\"time\"}", valid + "," + valid)) {
            mvc.perform(body(put(path), ownerJwt, "{\"version\":0,\"segments\":[" + invalid + "]}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        String formatted = "<script>alert(1)</script>";
        String request = "{\"version\":0,\"segments\":[{\"startMs\":0,\"endMs\":100,\"text\":\"" + formatted + "\"}]}";
        mvc.perform(body(put(path), ownerJwt, request)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, ownerJwt)).andExpect(status().isOk())
                .andExpect(jsonPath("$.segments[0].text").value(formatted));
        mvc.perform(body(put(path), ownerJwt, request)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
    }

    @Test
    void issuesPublishedCookieAndRejectsWrongLessonOrMedia() throws Exception {
        UUID first = ready(owner);
        UUID second = ready(owner);
        UUID firstLesson = create(first, ownerJwt);
        UUID secondLesson = create(second, ownerJwt);
        Cookie valid = playback(firstLesson, first);
        var claims = tokens.require(valid.getValue(), first);
        assertThat(claims.kind()).isEqualTo("PUBLISHED");
        assertThat(claims.lid()).isEqualTo(firstLesson);
        mvc.perform(get(stream(first)).header(HttpHeaders.RANGE, "bytes=0-3").cookie(valid))
                .andExpect(status().isPartialContent());
        for (UUID wrongLesson : List.of(secondLesson, UUID.randomUUID())) {
            var wrong = tokens.issuePublished(first, wrongLesson, owner);
            mvc.perform(get(stream(first)).cookie(new Cookie(valid.getName(), wrong.value())))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("PLAYBACK_CREDENTIAL_INVALID"));
        }
        mvc.perform(get(stream(second)).cookie(new Cookie(cookieName(second), valid.getValue())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void blocksPlaybackAndChangesAfterTakedownAndKeepsAttachedMediaDuringSweep() throws Exception {
        // AT-L17
        UUID mediaId = ready(owner);
        UUID id = create(mediaId, ownerJwt);
        var cookie = playback(id, mediaId);
        jdbc.update("UPDATE listening_lessons SET status = 'TAKEN_DOWN' WHERE lesson_id = ?", id);
        mvc.perform(post(LESSONS + "/" + id + "/playback").header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isNotFound());
        mvc.perform(body(put(LESSONS + "/" + id), ownerJwt, "{\"version\":0,\"title\":\"Attempt\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(get(stream(mediaId)).cookie(cookie)).andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("LESSON_UNAVAILABLE"));
        clock.advance(Duration.ofDays(2));
        media.sweep();
        assertThat(media.owned(owner, mediaId).status().name()).isEqualTo("READY");
    }

    @Test
    void protectsInternalAccessAndHidesForeignSummaries() throws Exception {
        // AT-A03 service-side authentication. The gateway assertion belongs to runtime smoke.
        UUID mine = create(ready(owner), ownerJwt);
        UUID theirs = create(ready(other), otherJwt);
        String internal = BASE + "/internal/lessons/" + mine + "/access";
        mvc.perform(get(internal).param("userId", owner.toString())).andExpect(status().isForbidden());
        mvc.perform(get(internal).param("userId", owner.toString()).header("X-Service-Key", "wrong"))
                .andExpect(status().isForbidden());
        mvc.perform(get(internal).param("userId", owner.toString()).header("X-Service-Key", serviceKey))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accessible").value(true))
                .andExpect(jsonPath("$.scope").value("PRIVATE")).andExpect(jsonPath("$.status").value("PUBLISHED"));
        mvc.perform(get(internal).param("userId", other.toString()).header("X-Service-Key", serviceKey))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accessible").value(false))
                .andExpect(jsonPath("$.scope").doesNotExist());
        mvc.perform(get(LESSONS + "/summaries").param("ids", theirs + "," + mine + "," + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(mine.toString()));
        mvc.perform(get(LESSONS + "/summaries").param("ids", String.join(",", Collections.nCopies(51, mine.toString())))
                        .header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isBadRequest());
    }

    @Test
    void enforcesPrivateLessonLimitAndFreesSlotOnDelete() throws Exception {
        configure(false, 1);
        UUID id = create(ready(owner), ownerJwt);
        UUID spare = ready(owner);
        mvc.perform(body(post(LESSONS), ownerJwt, uploadBody(spare, true, "PRIVATE")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LIMIT_REACHED"));
        mvc.perform(delete(LESSONS + "/" + id).header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isNoContent());
        create(spare, ownerJwt);
    }

    @Test
    void serializesConcurrentCreatesAtThePrivateLessonLimit() throws Exception {
        configure(false, 1);
        UUID first = ready(owner);
        UUID second = ready(owner);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var requests = List.of(first, second).stream().map(id -> executor.submit(() -> {
                if (!start.await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("Concurrent lesson creation did not start");
                }
                return mvc.perform(body(post(LESSONS), ownerJwt, uploadBody(id, true, "PRIVATE")))
                        .andReturn().getResponse().getStatus();
            })).toList();
            start.countDown();
            assertThat(List.of(requests.get(0).get(20, TimeUnit.SECONDS), requests.get(1).get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_lessons WHERE owner_user_id = ?",
                Long.class, owner)).isEqualTo(1);
    }

    @Test
    void disablesYoutubeCreateAndSourceChange() throws Exception {
        // AT-L05
        mvc.perform(body(post(LESSONS), ownerJwt, youtubeBody()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("YOUTUBE_DISABLED"));
        UUID id = create(ready(owner), ownerJwt);
        mvc.perform(body(put(LESSONS + "/" + id), ownerJwt,
                        "{\"version\":0,\"title\":\"Listening\",\"youtubeUrl\":\"" + ORIGINAL_URL + "\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("YOUTUBE_DISABLED"));
        assertThat(youtubeChecks).hasValue(0);
    }

    @Test
    void savesYoutubeSnapshotAndChecksAgainForPlaybackWithoutCookie() throws Exception {
        configure(true, 50);
        JsonNode created = response(mvc.perform(body(post(LESSONS), ownerJwt, youtubeBody()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.source.youtubeVideoId").value(VIDEO_ID))
                .andExpect(jsonPath("$.source.embed").value(true)).andExpect(jsonPath("$.source.youtubeUrl").doesNotExist())
                .andReturn().getResponse().getContentAsString());
        UUID id = UUID.fromString(created.path("id").asText());
        assertThat(jdbc.queryForObject("SELECT youtube_embed_checked_at IS NOT NULL FROM listening_lessons WHERE lesson_id = ?",
                Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_user_usage WHERE user_id = ?",
                Long.class, owner)).isZero();
        mvc.perform(post(LESSONS + "/" + id + "/playback").header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isOk()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.sourceType").value("YOUTUBE")).andExpect(jsonPath("$.youtube.embed").value(false))
                .andExpect(jsonPath("$.youtube.reason").value("MADE_FOR_KIDS"))
                .andExpect(jsonPath("$.youtube.watchUrl").value("https://www.youtube.com/watch?v=" + VIDEO_ID));
        assertThat(youtubeChecks).hasValue(2);
    }

    private String learner(UUID id, List<String> permissions) throws Exception {
        return bearer(id, "LEARNER", permissions);
    }

    private String bearer(UUID id, String role, List<String> permissions) throws Exception {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        long now = Instant.now().getEpochSecond();
        String header = encoder.encodeToString(JSON.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        String claims = encoder.encodeToString(JSON.writeValueAsBytes(Map.of("iss", "toeic-identity",
                "aud", "toeic-services", "sub", id, "roles", List.of(role), "permissions", permissions,
                "iat", now, "exp", now + 1800)));
        String unsigned = header + "." + claims;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(jwtSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "Bearer " + unsigned + "." + encoder.encodeToString(mac.doFinal(unsigned.getBytes(StandardCharsets.US_ASCII)));
    }

    private UUID reserve(UUID id) {
        return media.reserve(id, Tier.LEARNER, "fixture.mp4", 32, "video/mp4").media().id();
    }

    private UUID ready(UUID id) {
        UUID mediaId = reserve(id);
        media.upload(id, mediaId, 32L, () -> new ByteArrayInputStream(mp4(32)));
        return mediaId;
    }

    private UUID create(UUID mediaId, String jwt) throws Exception {
        var result = mvc.perform(body(post(LESSONS), jwt, uploadBody(mediaId, true, "PRIVATE")))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return UUID.fromString(response(result.getContentAsString()).path("id").asText());
    }

    private Cookie playback(UUID lesson, UUID mediaId) throws Exception {
        var result = mvc.perform(post(LESSONS + "/" + lesson + "/playback")
                        .header(HttpHeaders.AUTHORIZATION, ownerJwt).header("X-Forwarded-Proto", "https"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stream.url").value(stream(mediaId)))
                .andReturn().getResponse();
        String header = result.getHeader(HttpHeaders.SET_COOKIE);
        assertThat(header).contains("HttpOnly", "SameSite=Strict", "Secure", "Max-Age=300",
                "Path=" + BASE + "/media/" + mediaId + "/");
        String name = cookieName(mediaId);
        return new Cookie(name, header.substring(name.length() + 1, header.indexOf(';')));
    }

    private static String stream(UUID mediaId) {
        return BASE + "/media/" + mediaId + "/stream";
    }

    private static String cookieName(UUID mediaId) {
        return "lmt_" + mediaId.toString().replace("-", "");
    }

    private static JsonNode response(String body) {
        return JSON.readTree(body);
    }

    private static String uploadBody(UUID mediaId, boolean confirmed, String scope) {
        return "{\"scope\":\"" + scope + "\",\"title\":\"Listening\",\"sourceType\":\"UPLOAD\",\"mediaId\":\""
                + mediaId + "\",\"rightsConfirmed\":" + confirmed + "}";
    }

    private static String youtubeBody() {
        return "{\"scope\":\"PRIVATE\",\"title\":\"Listening\",\"sourceType\":\"YOUTUBE\",\"youtubeUrl\":\""
                + ORIGINAL_URL + "\",\"rightsConfirmed\":true}";
    }

    @Test
    void rejectsNullJsonBodyWithValidationFailed() throws Exception {
        String teacher = bearer(owner, "TEACHER", List.of("content:write"));
        UUID anyId = UUID.randomUUID();
        String path = LESSONS + "/" + anyId;
        mvc.perform(body(post(LESSONS), teacher, "null"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(body(put(path), teacher, "null"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(body(put(path + "/transcript"), teacher, "null"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        for (String action : List.of("publish", "archive", "restore")) {
            mvc.perform(body(post(path + "/" + action), teacher, "null"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }

    private static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, String jwt, String json) {
        return request.header(HttpHeaders.AUTHORIZATION, jwt).contentType("application/json")
                .content(json.getBytes(StandardCharsets.UTF_8));
    }
}
