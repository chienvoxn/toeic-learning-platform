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
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class ListeningCatalogDatabaseIntegrationTest {
    private static final String LESSONS = BASE + "/lessons";
    private static final String VIDEO_ID = "aBcD_123-Xy";
    private static final String YOUTUBE_URL = "https://youtu.be/" + VIDEO_ID + "?t=9";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static String schema;

    @TempDir Path root;
    private final UUID owner = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final UUID learner = UUID.randomUUID();
    private final String serviceKey = signingKey();
    private final ListeningTestFixtures.TestClock clock = new ListeningTestFixtures.TestClock();
    private final AtomicInteger youtubeChecks = new AtomicInteger();
    private String teacherJwt;
    private String otherJwt;
    private String learnerJwt;
    private String adminJwt;
    private TokenService auth;
    private PlaybackToken tokens;
    private MediaService media;
    private MockMvc mvc;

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
        schema = "listening_catalog_" + UUID.randomUUID().toString().replace("-", "");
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
        auth = new TokenService(signingKey(), JSON);
        teacherJwt = "Bearer " + auth.issue(owner, "TEACHER");
        otherJwt = "Bearer " + auth.issue(other, "TEACHER");
        learnerJwt = "Bearer " + auth.issue(learner, "LEARNER");
        adminJwt = "Bearer " + auth.issue(other, "ADMIN");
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
        tokens = new PlaybackToken(signingKey(), JSON, clock, settings.playbackTtl());
        var playback = new MediaPlayback(media, mediaRepository, lessons);
        YoutubeVideoStatusChecker checker = id -> {
            assertThat(id).isEqualTo(VIDEO_ID);
            return youtubeChecks.incrementAndGet() == 1 ? new YoutubeVideoStatusChecker.Result(true, null)
                    : YoutubeVideoStatusChecker.Result.denied(YoutubeVideoStatusChecker.Reason.MADE_FOR_KIDS);
        };
        var service = new LessonService(lessons, lessons, mediaRepository, media, checker, true, 50, 4, 2,
                writes, reads, clock);
        mvc = MockMvcBuilders.standaloneSetup(new LessonController(auth, service, tokens, settings, serviceKey),
                new ListeningController(auth, media, playback, tokens, store, settings))
                .setControllerAdvice(new ListeningErrors()).build();
    }

    @Test
    void wrongMethodOnCatalogRouteUsesSpringMethodNotAllowed() throws Exception {
        mvc.perform(delete(LESSONS).header(HttpHeaders.AUTHORIZATION, teacherJwt))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists(HttpHeaders.ALLOW));
    }

    @Test
    void draftMayOmitTopicAndLevelUntilPublish() throws Exception {
        // AT-L13
        UUID id = createUpload(ready(owner), "Travel practice", "CATALOG");
        update(id, teacherJwt, JSON.readTree("""
                {"version":0,"title":"Travel practice","topic":null,"level":null}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.version").value(1));
        expectError(action(id, "publish", 1, teacherJwt), 400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.details.field").value("topic"));
        update(id, teacherJwt, Map.of("version", 1, "title", "Travel practice", "topic", "TRAVEL"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        expectError(action(id, "publish", 2, teacherJwt), 400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.details.field").value("level"));
        update(id, teacherJwt, metadata(2, "Travel practice"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publishedAt").doesNotExist());
        action(id, "publish", 3, teacherJwt).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED")).andExpect(jsonPath("$.version").value(4))
                .andExpect(jsonPath("$.publishedAt").value(clock.instant().toString()));
    }

    @Test
    void publishedCatalogCannotLoseTopicOrLevel() throws Exception {
        UUID id = createUpload(ready(owner), "Classified lesson", "CATALOG");
        publish(id, metadata(0, "Classified lesson"));

        expectError(update(id, teacherJwt, JSON.readTree("""
                {"version":2,"title":"Without topic","topic":null,"level":"BEGINNER"}
                """)), 400, "VALIDATION_FAILED").andExpect(jsonPath("$.details.field").value("topic"));
        expectError(update(id, teacherJwt, JSON.readTree("""
                {"version":2,"title":"Without level","topic":"TRAVEL","level":null}
                """)), 400, "VALIDATION_FAILED").andExpect(jsonPath("$.details.field").value("level"));
        expectError(update(id, teacherJwt, Map.of("version", 2, "title", "Without classification")),
                400, "VALIDATION_FAILED").andExpect(jsonPath("$.details.field").value("topic"));

        mvc.perform(auth(get(path(id)), teacherJwt)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2)).andExpect(jsonPath("$.title").value("Classified lesson"));
        mvc.perform(get(LESSONS).param("topic", "TRAVEL").param("level", "BEGINNER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id.toString()));
        update(id, teacherJwt, Map.of("version", 2, "title", "Updated classified lesson", "topic", "OFFICE",
                "level", "BEGINNER")).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3)).andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.topic").value("OFFICE"));
    }

    @Test
    void concurrentEditsWithSameVersionHaveOneWinner() throws Exception {
        // AT-L14
        UUID id = createUpload(ready(owner), "Before", "CATALOG");
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var requests = List.of("First edit", "Second edit").stream().map(title -> executor.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return update(id, teacherJwt, metadata(0, title)).andReturn().getResponse();
            })).toList();
            start.countDown();
            var results = List.of(requests.get(0).get(20, TimeUnit.SECONDS), requests.get(1).get(20, TimeUnit.SECONDS));
            assertThat(results).extracting(response -> response.getStatus()).containsExactlyInAnyOrder(200, 409);
            for (var result : results) {
                var body = JSON.readTree(result.getContentAsString());
                if (result.getStatus() == 409) {
                    assertThat(body.path("code").asText()).isEqualTo("STALE_VERSION");
                } else {
                    assertThat(body.path("version").asLong()).isEqualTo(1);
                }
            }
        }
        assertThat(jdbc.queryForObject("SELECT version FROM listening_lessons WHERE lesson_id = ?", Long.class, id))
                .isEqualTo(1L);
    }

    @Test
    void validatesQuizOnUpdateAndPublishAndHidesQuizAfterUnpublish() throws Exception {
        // AT-L15
        UUID id = createUpload(ready(owner), "With quiz", "CATALOG");
        for (UUID invalid : List.of(quiz(other, 1, true), quiz(owner, 2, false), quiz(owner, 5, true),
                quiz(owner, 7, true), UUID.randomUUID())) {
            expectError(update(id, teacherJwt, quizMetadata(0, invalid)), 409, "LINKED_QUIZ_INVALID");
            jdbc.update("UPDATE listening_lessons SET linked_quiz_id = ?, topic = 'TRAVEL', level = 'BEGINNER'"
                    + " WHERE lesson_id = ?", invalid, id);
            expectError(action(id, "publish", 0, teacherJwt), 409, "LINKED_QUIZ_INVALID");
        }
        UUID valid = quiz(owner, 4, true);
        update(id, teacherJwt, quizMetadata(0, valid)).andExpect(status().isOk())
                .andExpect(jsonPath("$.linkedQuiz.quizId").value(valid.toString()))
                .andExpect(jsonPath("$.linkedQuiz.title").value("Listening quiz"))
                .andExpect(jsonPath("$.linkedQuiz.part").value(4))
                .andExpect(jsonPath("$.linkedQuiz.questions").doesNotExist());
        update(id, teacherJwt, metadata(1, "Retain quiz")).andExpect(status().isOk())
                .andExpect(jsonPath("$.linkedQuiz.quizId").value(valid.toString()));
        action(id, "publish", 2, teacherJwt).andExpect(status().isOk());
        mvc.perform(get(LESSONS)).andExpect(jsonPath("$.items[0].hasLinkedQuiz").value(true));

        jdbc.update("UPDATE toeic_quizzes SET published = false WHERE quiz_id = ?", valid);
        mvc.perform(auth(get(path(id)), learnerJwt)).andExpect(status().isOk())
                .andExpect(jsonPath("$.linkedQuiz").doesNotExist()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        mvc.perform(get(LESSONS)).andExpect(jsonPath("$.items[0].hasLinkedQuiz").value(false));
        update(id, teacherJwt, JSON.readTree("""
                {"version":3,"title":"Without quiz","topic":"TRAVEL","level":"BEGINNER","linkedQuizId":null}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.linkedQuiz").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT linked_quiz_id FROM listening_lessons WHERE lesson_id = ?",
                UUID.class, id)).isNull();
    }

    @Test
    void editsPublishedMetadataWithoutRevalidatingAnUnchangedHiddenQuiz() throws Exception {
        UUID published = createUpload(ready(owner), "Published with quiz", "CATALOG");
        UUID draft = createUpload(ready(owner), "Draft with quiz", "CATALOG");
        UUID quiz = quiz(owner, 2, true);
        update(published, teacherJwt, quizMetadata(0, quiz)).andExpect(status().isOk());
        update(draft, teacherJwt, quizMetadata(0, quiz)).andExpect(status().isOk());
        action(published, "publish", 1, teacherJwt).andExpect(status().isOk());
        jdbc.update("UPDATE toeic_quizzes SET published = false WHERE quiz_id = ?", quiz);

        update(published, teacherJwt, metadata(2, "Renamed lesson"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Renamed lesson"))
                .andExpect(jsonPath("$.version").value(3)).andExpect(jsonPath("$.linkedQuiz").doesNotExist());
        assertThat(jdbc.queryForObject("SELECT linked_quiz_id FROM listening_lessons WHERE lesson_id = ?",
                UUID.class, published)).isEqualTo(quiz);
        expectError(update(published, teacherJwt, quizMetadata(3, quiz)), 409, "LINKED_QUIZ_INVALID");
        expectError(action(draft, "publish", 1, teacherJwt), 409, "LINKED_QUIZ_INVALID");
    }

    @Test
    void catalogCreationAndDraftWritesCheckRoleAndOwnershipBeforeChangingRows() throws Exception {
        UUID mediaId = ready(owner);
        var creation = upload(mediaId, "Owned draft", "CATALOG");
        mvc.perform(post(LESSONS).contentType("application/json").content(JSON.writeValueAsBytes(creation)))
                .andExpect(status().isUnauthorized());
        expectError(mvc.perform(body(post(LESSONS), learnerJwt, creation)), 403, "FORBIDDEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_lessons", Long.class)).isZero();
        createdId(mvc.perform(body(post(LESSONS), adminJwt,
                upload(ready(other), "Admin draft", "CATALOG"))), "DRAFT");
        UUID id = createUpload(mediaId, "Owned draft", "CATALOG");
        var initial = jdbc.queryForMap("SELECT * FROM listening_lessons WHERE lesson_id = ?", id);
        mvc.perform(put(path(id)).contentType("application/json").content("{\"version\":0}"))
                .andExpect(status().isUnauthorized());
        for (String jwt : List.of(learnerJwt, otherJwt, adminJwt)) {
            mvc.perform(auth(get(path(id)), jwt)).andExpect(status().isNotFound());
            update(id, jwt, metadata(0, "Foreign edit")).andExpect(status().isNotFound());
        }
        assertThat(jdbc.queryForMap("SELECT * FROM listening_lessons WHERE lesson_id = ?", id)).isEqualTo(initial);
        mvc.perform(auth(get(path(id)), teacherJwt)).andExpect(status().isOk());
        update(id, teacherJwt, metadata(0, "Owner edit")).andExpect(status().isOk());
    }

    @Test
    void catalogListAndPublishedPlaybackCoverAllViewerRoles() throws Exception {
        UUID mediaId = ready(owner);
        UUID id = createUpload(mediaId, "Published playback", "CATALOG");
        publish(id, metadata(0, "Published playback"));
        var anonymous = mvc.perform(get(LESSONS)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id.toString())).andReturn().getResponse();
        var metadata = JSON.readTree(anonymous.getContentAsByteArray());
        assertThat(metadata.path("items").get(0).path("source").propertyNames()).containsExactly("type");
        assertThat(metadata.at("/items/0/source/type").asText()).isEqualTo("UPLOAD");
        mvc.perform(post(path(id) + "/playback")).andExpect(status().isUnauthorized());
        String learnerAtOwnerId = "Bearer " + auth.issue(owner, "LEARNER");
        for (String token : List.of(learnerAtOwnerId, learnerJwt, teacherJwt, otherJwt, adminJwt)) {
            var listed = mvc.perform(auth(get(LESSONS), token)).andExpect(status().isOk()).andReturn().getResponse();
            assertThat(JSON.readTree(listed.getContentAsByteArray())).isEqualTo(metadata);
            mvc.perform(auth(post(path(id) + "/playback"), token)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.stream.url").value(stream(mediaId)))
                    .andExpect(header().exists(HttpHeaders.SET_COOKIE));
        }
    }

    @Test
    void catalogLifecycleRejectsUnauthorizedActorsWithoutChangingVersionOrState() throws Exception {
        UUID id = createUpload(ready(owner), "Lifecycle", "CATALOG");
        update(id, teacherJwt, metadata(0, "Lifecycle")).andExpect(status().isOk());
        String learnerAtOwnerId = "Bearer " + auth.issue(owner, "LEARNER");
        long version = 1;
        for (String operation : List.of("publish", "archive", "restore")) {
            var initial = jdbc.queryForMap("SELECT * FROM listening_lessons WHERE lesson_id = ?", id);
            mvc.perform(post(path(id) + "/" + operation).contentType("application/json")
                    .content(JSON.writeValueAsBytes(Map.of("version", version)))).andExpect(status().isUnauthorized());
            action(id, operation, version, learnerAtOwnerId).andExpect(status().isForbidden());
            action(id, operation, version, otherJwt).andExpect(status().isNotFound());
            action(id, operation, version, adminJwt).andExpect(status().isNotFound());
            assertThat(jdbc.queryForMap("SELECT * FROM listening_lessons WHERE lesson_id = ?", id)).isEqualTo(initial);
            action(id, operation, version++, teacherJwt).andExpect(status().isOk());
        }
    }

    @Test
    void requiresContentWriteAndKeepsDraftsPrivateEvenFromAdmin() throws Exception {
        // AT-A02
        UUID mediaId = ready(owner);
        expectError(mvc.perform(body(post(LESSONS), learnerJwt, upload(mediaId, "Denied", "CATALOG"))),
                403, "FORBIDDEN");
        UUID id = createUpload(mediaId, "Owned draft", "CATALOG");
        for (String jwt : List.of(otherJwt, adminJwt)) {
            mvc.perform(auth(get(path(id)), jwt)).andExpect(status().isNotFound());
            mvc.perform(auth(get(path(id) + "/transcript"), jwt)).andExpect(status().isNotFound());
            update(id, jwt, metadata(0, "Foreign change")).andExpect(status().isNotFound());
            action(id, "publish", 0, jwt).andExpect(status().isNotFound());
            mvc.perform(auth(post(path(id) + "/playback"), jwt)).andExpect(status().isNotFound());
        }
        mvc.perform(get(path(id))).andExpect(status().isUnauthorized());
        mvc.perform(auth(get(LESSONS + "/mine").param("scope", "CATALOG").param("status", "DRAFT"), teacherJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(id.toString()))
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(auth(get(LESSONS + "/mine").param("scope", "CATALOG"), otherJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void listsOnlyPublishedCatalogWithLiteralSearchAndMetadataProjection() throws Exception {
        UUID literal = createUpload(ready(owner), "100%_Plan\\!", "CATALOG");
        UUID wildcard = createUpload(ready(owner), "100XYPlan", "CATALOG");
        createUpload(ready(owner), "100%_Plan\\! draft", "CATALOG");
        createUpload(ready(owner), "100%_Plan\\! private", "PRIVATE");
        UUID youtube = createYoutube("YouTube lesson");
        var transcript = Map.of("version", 0, "segments", List.of(Map.of(
                "startMs", 0, "endMs", 100, "text", "<script>plain</script>")));
        mvc.perform(body(put(path(literal) + "/transcript"), teacherJwt, transcript)).andExpect(status().isOk());
        publish(literal, metadata(1, "100%_Plan\\!"));
        clock.advance(Duration.ofSeconds(1));
        publish(wildcard, Map.of("version", 0, "title", "100XYPlan", "description", "City Walk",
                "topic", "DAILY_LIFE", "level", "INTERMEDIATE"));
        clock.advance(Duration.ofSeconds(1));
        publish(youtube, metadata(0, "YouTube lesson"));

        mvc.perform(get(LESSONS)).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.size").value(2)).andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.items[0].id").value(youtube.toString()))
                .andExpect(jsonPath("$.items[1].id").value(wildcard.toString()));
        var list = mvc.perform(get(LESSONS).param("page", "1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(literal.toString())).andReturn().getResponse();
        var item = JSON.readTree(list.getContentAsString()).path("items").get(0);
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("id", "title", "description", "topic", "level",
                "source", "publishedAt", "hasTranscript", "hasLinkedQuiz", "hasExercises");
        assertThat(item.path("source").propertyNames()).containsExactly("type");
        assertThat(item.path("hasTranscript").asBoolean()).isTrue();
        for (String query : List.of("%_", "\\!", "100%_pLaN\\!")) {
            mvc.perform(get(LESSONS).param("q", query)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.items[0].id").value(literal.toString()));
        }
        mvc.perform(get(LESSONS).param("q", "city walk")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(wildcard.toString()));
        mvc.perform(get(LESSONS).param("topic", "TRAVEL").param("level", "BEGINNER").param("source", "YOUTUBE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(youtube.toString()))
                .andExpect(jsonPath("$.items[0].source.youtubeVideoId").doesNotExist());
        for (var entry : Map.of("topic", "UNKNOWN", "level", "EXPERT", "source", "FILE", "q", "x".repeat(121),
                "page", "-1").entrySet()) {
            expectError(mvc.perform(get(LESSONS).param(entry.getKey(), entry.getValue())), 400, "VALIDATION_FAILED")
                    .andExpect(jsonPath("$.details.field").value(entry.getKey()));
        }
        mvc.perform(auth(get(path(literal) + "/transcript"), learnerJwt)).andExpect(status().isOk())
                .andExpect(jsonPath("$.segments[0].text").value("<script>plain</script>"));
    }

    @Test
    void publishedPlaybackWorksForLearnerAndArchiveRevokesAccess() throws Exception {
        // AT-L17 (archive path)
        UUID mediaId = ready(owner);
        UUID id = createUpload(mediaId, "Published playback", "CATALOG");
        publish(id, metadata(0, "Published playback"));
        mvc.perform(get(path(id))).andExpect(status().isUnauthorized());
        mvc.perform(auth(get(path(id)), learnerJwt)).andExpect(status().isOk())
                .andExpect(jsonPath("$.isOwner").value(false)).andExpect(jsonPath("$.ownerUserId").doesNotExist());

        mvc.perform(post(path(id) + "/playback")).andExpect(status().isUnauthorized());
        Cookie cookie = playback(id, mediaId, learnerJwt, "PUBLISHED", learner);
        mvc.perform(get(stream(mediaId)).cookie(cookie).header(HttpHeaders.RANGE, "bytes=0-3"))
                .andExpect(status().isPartialContent());
        action(id, "archive", 2, teacherJwt).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED")).andExpect(jsonPath("$.version").value(3));
        mvc.perform(auth(get(path(id)), learnerJwt)).andExpect(status().isNotFound());
        mvc.perform(auth(get(path(id)), teacherJwt)).andExpect(status().isOk());
        mvc.perform(auth(post(path(id) + "/playback"), teacherJwt)).andExpect(status().isNotFound());
        expectError(mvc.perform(get(stream(mediaId)).cookie(cookie)), 410, "LESSON_UNAVAILABLE");
        expectError(update(id, teacherJwt, metadata(3, "Archived")), 409, "INVALID_STATE");
        expectError(action(id, "archive", 3, teacherJwt), 409, "INVALID_STATE");
        action(id, "restore", 3, teacherJwt).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED")).andExpect(jsonPath("$.version").value(4));
    }

    @Test
    void draftPreviewBelongsToOwnerAndBecomesInvalidAfterPublish() throws Exception {
        UUID mediaId = ready(owner);
        UUID id = createUpload(mediaId, "Preview only", "CATALOG");
        mvc.perform(auth(post(path(id) + "/playback"), learnerJwt)).andExpect(status().isNotFound());
        Cookie preview = playback(id, mediaId, teacherJwt, "PREVIEW_DRAFT", owner);
        mvc.perform(get(stream(mediaId)).cookie(preview)).andExpect(status().isOk());
        Cookie wrongViewer = new Cookie(preview.getName(), tokens.issueDraftPreview(mediaId, id, other).value());
        expectError(mvc.perform(get(stream(mediaId)).cookie(wrongViewer)), 401, "PLAYBACK_CREDENTIAL_INVALID");
        Cookie wrongState = new Cookie(preview.getName(), tokens.issuePublished(mediaId, id, owner).value());
        expectError(mvc.perform(get(stream(mediaId)).cookie(wrongState)), 410, "LESSON_UNAVAILABLE");
        publish(id, metadata(0, "Preview only"));
        expectError(mvc.perform(get(stream(mediaId)).cookie(preview)), 410, "LESSON_UNAVAILABLE");
    }

    @Test
    void replacingDraftSourceRevokesOldCookieAndPublishedOrArchivedSourceIsLocked() throws Exception {
        UUID oldMedia = ready(owner);
        UUID replacement = ready(owner);
        UUID id = createUpload(oldMedia, "Replace source", "CATALOG");
        Cookie preview = playback(id, oldMedia, teacherJwt, "PREVIEW_DRAFT", owner);
        update(id, teacherJwt, Map.of("version", 0, "title", "Changed source", "topic", "TRAVEL", "level",
                "BEGINNER", "mediaId", replacement)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        expectError(mvc.perform(get(stream(oldMedia)).cookie(preview)), 410, "MEDIA_UNAVAILABLE");
        assertThat(media.owned(owner, oldMedia).status().name()).isEqualTo("DELETED");
        action(id, "publish", 1, teacherJwt).andExpect(status().isOk());
        expectError(update(id, teacherJwt, Map.of("version", 2, "title", "Locked", "youtubeUrl", YOUTUBE_URL)),
                409, "SOURCE_LOCKED");
        update(id, teacherJwt, Map.of("version", 2, "title", "Same media", "topic", "TRAVEL", "level",
                "BEGINNER", "mediaId", replacement)).andExpect(status().isOk());
        action(id, "archive", 3, teacherJwt).andExpect(status().isOk());
        expectError(update(id, teacherJwt, Map.of("version", 4, "title", "Locked", "mediaId", ready(owner))),
                409, "SOURCE_LOCKED");
    }

    @Test
    void youtubeRechecksEmbeddingAndDoesNotIssueCookies() throws Exception {
        UUID id = createYoutube("YouTube draft");
        mvc.perform(auth(post(path(id) + "/playback"), teacherJwt)).andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.youtube.embed").value(false))
                .andExpect(jsonPath("$.youtube.reason").value("MADE_FOR_KIDS"));
        mvc.perform(auth(post(path(id) + "/playback"), learnerJwt)).andExpect(status().isNotFound());
        publish(id, metadata(0, "YouTube published"));
        mvc.perform(auth(post(path(id) + "/playback"), learnerJwt)).andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.youtube.watchUrl").value("https://www.youtube.com/watch?v=" + VIDEO_ID));
        assertThat(youtubeChecks).hasValue(3);
    }

    @Test
    void internalAccessAndSummariesIncludeOnlyEligibleCatalog() throws Exception {
        UUID draft = createUpload(ready(owner), "Draft", "CATALOG");
        UUID published = createUpload(ready(owner), "Published", "CATALOG");
        UUID mine = createUpload(ready(owner), "Private", "PRIVATE");
        publish(published, metadata(0, "Published"));
        mvc.perform(get(internal(published)).param("userId", learner.toString()))
                .andExpect(status().isForbidden());
        access(published, learner).andExpect(jsonPath("$.accessible").value(true));
        access(draft, owner).andExpect(jsonPath("$.accessible").value(false));
        access(draft, learner).andExpect(jsonPath("$.accessible").value(false));
        access(mine, learner).andExpect(jsonPath("$.accessible").value(false));
        mvc.perform(auth(get(LESSONS + "/summaries").param("ids", draft + "," + published + "," + mine), learnerJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(published.toString()));
        action(published, "archive", 2, teacherJwt).andExpect(status().isOk());
        access(published, learner).andExpect(jsonPath("$.accessible").value(false));
        mvc.perform(auth(get(LESSONS + "/summaries").param("ids", published.toString()), learnerJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void catalogLimitCountsDraftPublishedArchivedAndDeleteFreesQuota() throws Exception {
        UUID attached = ready(owner);
        UUID draft = createUpload(attached, "Attached", "CATALOG");
        UUID published = createUpload(ready(owner), "Published", "CATALOG");
        UUID archived = createUpload(ready(owner), "Archived", "CATALOG");
        publish(published, metadata(0, "Published"));
        publish(archived, metadata(0, "Archived"));
        action(archived, "archive", 2, teacherJwt).andExpect(status().isOk());
        createUpload(ready(owner), "Other draft", "CATALOG");
        UUID spare = ready(owner);
        expectError(mvc.perform(body(post(LESSONS), teacherJwt, upload(spare, "Over limit", "CATALOG"))),
                409, "LIMIT_REACHED");
        expectError(mvc.perform(auth(delete(BASE + "/media/" + attached), teacherJwt)), 409, "MEDIA_IN_USE");
        mvc.perform(body(put(path(draft) + "/transcript"), teacherJwt,
                Map.of("version", 0, "segments", List.of(Map.of("startMs", 0, "endMs", 1, "text", "Before delete")))))
                .andExpect(status().isOk());
        Cookie preview = playback(draft, attached, teacherJwt, "PREVIEW_DRAFT", owner);
        mvc.perform(auth(delete(path(draft)), teacherJwt)).andExpect(status().isNoContent());
        expectError(mvc.perform(get(stream(attached)).cookie(preview)), 410, "LESSON_UNAVAILABLE");
        access(draft, owner).andExpect(jsonPath("$.accessible").value(false));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_transcript_segments WHERE lesson_id = ?",
                Long.class, draft)).isZero();
        assertThat(media.owned(owner, attached).status().name()).isEqualTo("DELETED");
        assertThat(jdbc.queryForObject("SELECT video_count FROM listening_user_usage WHERE user_id = ?",
                Integer.class, owner)).isEqualTo(4);
        createUpload(spare, "Slot recovered", "CATALOG");
    }

    private UUID ready(UUID user) {
        UUID id = media.reserve(user, Tier.TEACHER, "fixture.mp4", 32, "video/mp4").media().id();
        media.upload(user, id, 32L, () -> new ByteArrayInputStream(mp4(32)));
        return id;
    }

    private UUID quiz(UUID user, int part, boolean published) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO toeic_quizzes (quiz_id, owner_user_id, title, part, published) VALUES (?, ?, ?, ?, ?)",
                id, user, "Listening quiz", part, published);
        return id;
    }

    private UUID createUpload(UUID mediaId, String title, String scope) throws Exception {
        return createdId(mvc.perform(body(post(LESSONS), teacherJwt, upload(mediaId, title, scope))),
                scope.equals("CATALOG") ? "DRAFT" : "PUBLISHED");
    }

    private UUID createYoutube(String title) throws Exception {
        return createdId(mvc.perform(body(post(LESSONS), teacherJwt, Map.of("scope", "CATALOG", "title", title,
                "sourceType", "YOUTUBE", "youtubeUrl", YOUTUBE_URL, "rightsConfirmed", true))), "DRAFT");
    }

    private static UUID createdId(ResultActions result, String state) throws Exception {
        var response = result.andExpect(status().isCreated()).andExpect(jsonPath("$.status").value(state))
                .andExpect(jsonPath("$.isOwner").value(true)).andReturn().getResponse();
        return UUID.fromString(JSON.readTree(response.getContentAsString()).path("id").asText());
    }

    private void publish(UUID id, Map<String, ?> metadata) throws Exception {
        update(id, teacherJwt, metadata).andExpect(status().isOk());
        action(id, "publish", ((Number) metadata.get("version")).longValue() + 1, teacherJwt)
                .andExpect(status().isOk());
    }

    private ResultActions update(UUID id, String jwt, Object json) throws Exception {
        return mvc.perform(body(put(path(id)), jwt, json));
    }

    private ResultActions action(UUID id, String action, long version, String jwt) throws Exception {
        return mvc.perform(body(post(path(id) + "/" + action), jwt, Map.of("version", version)));
    }

    private ResultActions access(UUID id, UUID user) throws Exception {
        return mvc.perform(get(internal(id)).param("userId", user.toString()).header("X-Service-Key", serviceKey))
                .andExpect(status().isOk());
    }

    private Cookie playback(UUID lessonId, UUID mediaId, String jwt, String kind, UUID viewer) throws Exception {
        var response = mvc.perform(auth(post(path(lessonId) + "/playback"), jwt).header("X-Forwarded-Proto", "https"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stream.url").value(stream(mediaId)))
                .andReturn().getResponse();
        String header = response.getHeader(HttpHeaders.SET_COOKIE);
        String name = "lmt_" + mediaId.toString().replace("-", "");
        assertThat(header).startsWith(name + "=").contains("HttpOnly", "SameSite=Strict", "Secure",
                "Max-Age=300", "Path=" + BASE + "/media/" + mediaId + "/");
        String value = header.substring(name.length() + 1, header.indexOf(';'));
        var claims = tokens.require(value, mediaId);
        assertThat(claims.lid()).isEqualTo(lessonId);
        assertThat(claims.kind()).isEqualTo(kind);
        assertThat(claims.sub()).isEqualTo(viewer);
        return new Cookie(name, value);
    }

    private static ResultActions expectError(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private static Map<String, Object> upload(UUID mediaId, String title, String scope) {
        return Map.of("scope", scope, "title", title, "sourceType", "UPLOAD", "mediaId", mediaId,
                "rightsConfirmed", true);
    }

    private static Map<String, Object> metadata(long version, String title) {
        return Map.of("version", version, "title", title, "topic", "TRAVEL", "level", "BEGINNER");
    }

    private static Map<String, Object> quizMetadata(long version, UUID quiz) {
        return Map.of("version", version, "title", "With quiz", "topic", "TRAVEL", "level", "BEGINNER",
                "linkedQuizId", quiz);
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String jwt) {
        return request.header(HttpHeaders.AUTHORIZATION, jwt);
    }

    private static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, String jwt, Object json) {
        return auth(request, jwt).contentType("application/json").content(JSON.writeValueAsBytes(json));
    }

    private static String path(UUID id) {
        return LESSONS + "/" + id;
    }

    private static String stream(UUID id) {
        return BASE + "/media/" + id + "/stream";
    }

    private static String internal(UUID id) {
        return BASE + "/internal/lessons/" + id + "/access";
    }
}
