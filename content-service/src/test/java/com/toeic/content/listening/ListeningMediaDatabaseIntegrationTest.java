package com.toeic.content.listening;

import static com.toeic.content.listening.ListeningTestFixtures.mp4;
import static com.toeic.content.listening.ListeningTestFixtures.signingKey;
import static com.toeic.content.listening.entrypoints.ListeningController.BASE;
import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.toeic.content.ContentApplication;
import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.listening.adapters.DiskMediaStorage;
import com.toeic.content.listening.adapters.PlaybackToken;
import com.toeic.content.listening.core.*;
import com.toeic.content.listening.core.MediaQuota.Limits;
import com.toeic.content.listening.core.MediaQuota.Tier;
import com.toeic.content.listening.core.MediaQuota.Usage;
import com.toeic.content.listening.core.MediaRecord.Status;
import com.toeic.content.listening.data.JdbcLessonRepository;
import com.toeic.content.listening.data.JdbcMediaRepository;
import com.toeic.content.listening.entrypoints.ListeningController;
import com.toeic.content.listening.entrypoints.ListeningErrors;
import com.toeic.content.listening.entrypoints.ListeningUploadFilter;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.servlet.filter.OrderedFormContentFilter;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class ListeningMediaDatabaseIntegrationTest {
    private static final long MIB = 1024 * 1024;
    private static final long MIN_FREE = 5 * 1024 * MIB;
    private static final long CAP = 20 * 1024 * MIB;
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();
    private static final Duration PLAYBACK_TTL = Duration.ofSeconds(300);
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static String schema;

    @TempDir Path root;
    private final String secret = signingKey();
    private final String jwtSecret = signingKey();
    private final ListeningTestFixtures.TestClock clock = new ListeningTestFixtures.TestClock();
    private DiskMediaStorage storage;
    private JdbcLessonRepository lessons;
    private JdbcMediaRepository repository;
    private MediaService media;
    private MockMvc mvc;
    private TokenService auth;
    private String ownerJwt;
    private String otherJwt;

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
        schema = "listening_" + UUID.randomUUID().toString().replace("-", "");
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
        jdbc.execute("TRUNCATE listening_exercise_questions, listening_transcript_segments, listening_lessons, listening_media, listening_user_usage");
        storage = spy(new DiskMediaStorage(root));
        doReturn(2 * CAP).when(storage).usableSpace();
        lessons = new JdbcLessonRepository(jdbc);
        repository = new JdbcMediaRepository(jdbc);
        auth = new TokenService(jwtSecret, JSON);
        ownerJwt = bearer(List.of("listening:private:write"));
        otherJwt = "Bearer " + auth.issue(OTHER, "ADMIN");
        configure(CAP, 5, 20);
    }

    private void configure(long cap, int maxAttempts, int backlog) {
        var settings = new MediaSettings(new Limits(3, 100 * MIB, 300 * MIB), new Limits(20, 200 * MIB, 2048 * MIB),
                cap, MIN_FREE, Duration.ofMinutes(30), PLAYBACK_TTL, Duration.ofSeconds(10), Duration.ofSeconds(120),
                maxAttempts, backlog);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        media = new MediaService(repository, storage, lessons, settings, tx, clock);
        var playback = new MediaPlayback(media, repository, lessons);
        var tokens = new PlaybackToken(secret, JSON, clock, PLAYBACK_TTL);
        mvc = MockMvcBuilders.standaloneSetup(new ListeningController(auth, media, playback, tokens, storage, settings))
                .addFilters(new ListeningUploadFilter()).setControllerAdvice(new ListeningErrors()).build();
    }

    @Test
    void acceptsValidFiveMibUploadAndProvidesQuotaStatusAndList() throws Exception {
        // AT-M01, AT-M09
        byte[] bytes = mp4(5 * (int) MIB);
        var response = reserveHttp(ownerJwt, bytes.length, "../../etc/passwd.mp4");
        assertThat(response.getStatus()).isEqualTo(201);
        var reservation = json(response);
        assertThat(reservation.path("maxBytes").asLong()).isEqualTo(bytes.length);
        assertThat(reservation.at("/quota/videoCount").asInt()).isOne();
        assertThat(reservation.path("status").asText()).isEqualTo("RESERVED");
        UUID id = UUID.fromString(reservation.path("mediaId").asText());
        mvc.perform(put(reservation.path("uploadUrl").asText()).header(HttpHeaders.AUTHORIZATION, ownerJwt)
                        .contentType("application/octet-stream").content(bytes))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.sizeBytes").value(bytes.length)).andExpect(jsonPath("$.faststart").value(true));
        assertThat(usage()).isEqualTo(new Usage(1, bytes.length));
        assertThat(Files.size(finalPath(record(id)))).isEqualTo(bytes.length);
        assertThat(record(id).originalName()).isEqualTo("passwd.mp4");
        assertThat(root.resolve("../../etc/passwd.mp4").normalize()).doesNotExist();
        try (var paths = Files.walk(root)) {
            assertThat(paths.filter(Files::isRegularFile).toList()).containsExactly(finalPath(record(id)));
        }
        mvc.perform(get(mediaUrl(id)).header(HttpHeaders.AUTHORIZATION, ownerJwt)).andExpect(status().isOk())
                .andExpect(jsonPath("$.originalName").value("passwd.mp4")).andExpect(jsonPath("$.storageKey").doesNotExist())
                .andExpect(jsonPath("$.sha256").doesNotExist()).andExpect(jsonPath("$.ownerUserId").doesNotExist());
        mvc.perform(get(BASE + "/quota").header(HttpHeaders.AUTHORIZATION, ownerJwt)).andExpect(status().isOk())
                .andExpect(jsonPath("$.usage.usedBytes").value(bytes.length)).andExpect(jsonPath("$.limits.maxVideos").value(3));
        mvc.perform(get(BASE + "/media/mine").header(HttpHeaders.AUTHORIZATION, ownerJwt)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.items[0].mediaId").value(id.toString()));
    }

    @Test
    void teacherAndAdminCanReserveOneHundredFiftyMibAtTeacherQuota() throws Exception {
        for (String role : List.of("TEACHER", "ADMIN")) {
            UUID subject = UUID.randomUUID();
            String token = mediaWriter(subject, role);
            long requested = 150 * MIB;
            var response = reserveHttp(token, requested);
            assertThat(response.getStatus()).as(role).isEqualTo(201);
            UUID id = UUID.fromString(json(response).path("mediaId").asText());
            assertThat(record(id).owner()).isEqualTo(subject);
            assertThat(record(id).status()).isEqualTo(Status.RESERVED);
            assertThat(repository.account(subject).usage()).isEqualTo(new Usage(1, requested));
            mvc.perform(get(BASE + "/quota").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.limits.maxFileBytes").value(200 * MIB))
                    .andExpect(jsonPath("$.limits.maxVideos").value(20));
        }
    }

    @Test
    void mediaWriteRoutesEnforceRoleAndOwnershipWithoutChangingDeniedRows() throws Exception {
        byte[] bytes = mp4(32);
        assertThat(reserveHttp(null, bytes.length).getStatus()).isEqualTo(401);
        assertThat(reserveHttp(bearer(List.of()), bytes.length).getStatus()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_media", Long.class)).isZero();
        for (String role : List.of("LEARNER", "TEACHER", "ADMIN")) {
            UUID subject = UUID.randomUUID();
            String token = mediaWriter(subject, role);
            var response = reserveHttp(token, bytes.length);
            assertThat(response.getStatus()).as(role).isEqualTo(201);
            UUID id = UUID.fromString(json(response).path("mediaId").asText());
            var reserved = record(id);
            mvc.perform(put(uploadUrl(id)).content(bytes)).andExpect(status().isUnauthorized());
            assertDeniedMediaWritesLeaveState(reserved, subject, bytes.length, false);
            for (String otherRole : List.of("LEARNER", "TEACHER", "ADMIN")) {
                String foreignToken = mediaWriter(OTHER, otherRole);
                mvc.perform(put(uploadUrl(id)).header(HttpHeaders.AUTHORIZATION, foreignToken).content(bytes))
                        .andExpect(status().isNotFound());
                assertDeniedMediaWritesLeaveState(reserved, subject, bytes.length, false);
            }
            mvc.perform(put(uploadUrl(id)).header(HttpHeaders.AUTHORIZATION, token).content(bytes))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
            var ready = record(id);
            mvc.perform(delete(mediaUrl(id))).andExpect(status().isUnauthorized());
            assertDeniedMediaWritesLeaveState(ready, subject, bytes.length, true);
            for (String otherRole : List.of("LEARNER", "TEACHER", "ADMIN")) {
                mvc.perform(delete(mediaUrl(id)).header(HttpHeaders.AUTHORIZATION,
                                mediaWriter(OTHER, otherRole)))
                        .andExpect(status().isNotFound());
                assertDeniedMediaWritesLeaveState(ready, subject, bytes.length, true);
            }
            mvc.perform(delete(mediaUrl(id)).header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isNoContent());
            assertThat(record(id).status()).isEqualTo(Status.DELETED);
            assertThat(repository.account(subject).usage()).isEqualTo(new Usage(0, 0));
            assertThat(finalPath(ready)).doesNotExist();
        }
    }

    private void assertDeniedMediaWritesLeaveState(MediaRecord expected, UUID subject, int bytes, boolean ready) {
        assertThat(record(expected.id())).isEqualTo(expected);
        assertThat(repository.account(subject).usage()).isEqualTo(new Usage(1, bytes));
        assertThat(repository.account(OTHER).usage()).isEqualTo(new Usage(0, 0));
        assertThat(partPath(expected)).doesNotExist();
        assertThat(Files.exists(finalPath(expected))).isEqualTo(ready);
    }

    @Test
    void rejectsFourthLearnerVideoWithoutInsertingRow() throws Exception {
        // AT-M02
        for (int i = 0; i < 3; i++) {
            reserve(32);
        }
        var response = reserveHttp(ownerJwt, 32);
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(json(response).at("/details/limit").asText()).isEqualTo("VIDEO_COUNT");
        assertThat(repository.countOwned(OWNER)).isEqualTo(3);
    }

    @Test
    void rejectsOversizedLearnerDeclarationBeforeUpload() throws Exception {
        // AT-M03
        var response = reserveHttp(ownerJwt, 101 * MIB);
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(json(response).path("code").asText()).isEqualTo("FILE_TOO_LARGE");
        assertThat(repository.countOwned(OWNER)).isZero();
    }

    @Test
    void mismatchedContentLengthRejectsAndRefundsWithoutReadingBody() {
        // AT-M04
        MediaRecord reservation = reserve(10 * MIB);
        assertError(() -> media.upload(OWNER, reservation.id(), 11 * MIB, () -> {
            throw new AssertionError("Mismatched request body was opened");
        }), 400, "SIZE_MISMATCH");
        assertThat(record(reservation.id()).status()).isEqualTo(Status.REJECTED);
        assertThat(partPath(reservation)).doesNotExist();
        assertThat(usage()).isEqualTo(new Usage(0, 0));
    }

    @Test
    void missingContentLengthPreservesReservationAndAllowsRetry() throws Exception {
        MediaRecord reservation = reserve(32);
        mvc.perform(put(uploadUrl(reservation.id())).header(HttpHeaders.AUTHORIZATION, ownerJwt)
                        .header(HttpHeaders.TRANSFER_ENCODING, "chunked").contentType("application/octet-stream"))
                .andExpect(status().isLengthRequired()).andExpect(jsonPath("$.code").value("LENGTH_REQUIRED"));
        MediaRecord afterFailure = record(reservation.id());
        assertThat(afterFailure.status()).isEqualTo(Status.RESERVED);
        assertThat(afterFailure.expiresAt()).isEqualTo(reservation.expiresAt());
        assertThat(usage()).isEqualTo(new Usage(1, 32));
        assertThat(partPath(reservation)).doesNotExist();

        mvc.perform(put(uploadUrl(reservation.id())).header(HttpHeaders.AUTHORIZATION, ownerJwt)
                        .contentType("application/octet-stream").content(mp4(32)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
        assertThat(usage()).isEqualTo(new Usage(1, 32));
    }

    @Test
    void failedFinalizationRollsBackAndRemovesPromotedFileBeforeRetry() throws Exception {
        repository = spy(repository);
        configure(CAP, 5, 20);
        byte[] bytes = mp4(64);
        MediaRecord reservation = reserve(bytes.length);
        doAnswer(invocation -> {
            assertThat(finalPath(reservation)).exists();
            assertThat(record(reservation.id()).status()).isEqualTo(Status.READY);
            throw new DataAccessResourceFailureException("Fixture database failure");
        }).doCallRealMethod().when(repository).adjust(eq(OWNER), eq(0), eq(0L), any(Instant.class));

        mvc.perform(put(uploadUrl(reservation.id())).header(HttpHeaders.AUTHORIZATION, ownerJwt).content(bytes))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("Fixture database failure"))));
        assertThat(record(reservation.id()).status()).isEqualTo(Status.RESERVED);
        assertThat(partPath(reservation)).doesNotExist();
        assertThat(finalPath(reservation)).doesNotExist();
        assertThat(usage()).isEqualTo(new Usage(1, bytes.length));

        assertThat(upload(reservation, bytes).status()).isEqualTo(Status.READY);
        assertThat(Files.readAllBytes(finalPath(reservation))).isEqualTo(bytes);
        assertThat(usage()).isEqualTo(new Usage(1, bytes.length));
    }

    @Test
    void concurrentReservationsAllowExactlyThreeOfTen() throws Exception {
        // AT-M05
        try (var pool = Executors.newFixedThreadPool(10)) {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> requests = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                requests.add(pool.submit(() -> {
                    await(start);
                    return reserveHttp(ownerJwt, 32).getStatus();
                }));
            }
            start.countDown();
            List<Integer> codes = new ArrayList<>();
            for (var request : requests) {
                codes.add(request.get(20, TimeUnit.SECONDS));
            }
            assertThat(codes).containsExactlyInAnyOrder(201, 201, 201, 409, 409, 409, 409, 409, 409, 409);
        }
        assertThat(usage()).isEqualTo(new Usage(3, 96));
        assertThat(repository.countOwned(OWNER)).isEqualTo(3);
    }

    @Test
    void rejectsHtmlDisguisedAsMp4AndPurgesIt() throws Exception {
        // AT-M06
        byte[] html = "<html><body>not video</body></html>".getBytes(StandardCharsets.US_ASCII);
        MediaRecord reservation = reserve(html.length);
        mvc.perform(put(uploadUrl(reservation.id())).header(HttpHeaders.AUTHORIZATION, ownerJwt).content(html))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("INVALID_MP4"))
                .andExpect(jsonPath("$.details.reason").value("BAD_FTYP"));
        assertThat(record(reservation.id()).status()).isEqualTo(Status.REJECTED);
        assertThat(partPath(reservation)).doesNotExist();
        assertThat(record(reservation.id()).purgedAt()).isNotNull();
        assertThat(usage()).isEqualTo(new Usage(0, 0));
    }

    @Test
    void ownershipAppliesToAdminAndPermissionIsRequired() throws Exception {
        // AT-M10, AT-P14
        MediaRecord reservation = ready(32);
        mvc.perform(put(uploadUrl(reservation.id())).header(HttpHeaders.AUTHORIZATION, otherJwt).content(mp4(32)))
                .andExpect(status().isNotFound());
        mvc.perform(delete(mediaUrl(reservation.id())).header(HttpHeaders.AUTHORIZATION, otherJwt))
                .andExpect(status().isNotFound());
        mvc.perform(get(mediaUrl(reservation.id())).header(HttpHeaders.AUTHORIZATION, otherJwt))
                .andExpect(status().isNotFound());
        mvc.perform(post(mediaUrl(reservation.id()) + "/playback").header(HttpHeaders.AUTHORIZATION, otherJwt))
                .andExpect(status().isNotFound());
        assertThat(reserveHttp(null, 32).getStatus()).isEqualTo(401);
        assertThat(reserveHttp(bearer(List.of()), 32).getStatus()).isEqualTo(403);
    }

    @Test
    void rejectsReservationsBelowMinimumDiskSpace() throws Exception {
        // AT-M11
        doReturn(MIN_FREE - 1).when(storage).usableSpace();
        storageFull("DISK_FREE");
        assertThat(repository.countOwned(OWNER)).isZero();
        assertThat(usage()).isEqualTo(new Usage(0, 0));
    }

    @Test
    void rejectsReservationsAboveGlobalAllocatedCap() throws Exception {
        // AT-M12, AT-M24
        configure(64, 5, 20);
        reserve(64);
        storageFull("GLOBAL_CAP");
        assertThat(usage()).isEqualTo(new Usage(1, 64));
    }


    @Test
    void retryStartsFromZeroAndSecondConcurrentPutDoesNotRead() throws Exception {
        // AT-M13, AT-M22
        byte[] bytes = mp4(64);
        MediaRecord reservation = reserve(bytes.length);
        assertError(() -> media.upload(OWNER, reservation.id(), bytes.length, () -> new InputStream() {
            private boolean sent;

            @Override
            public int read() {
                throw new AssertionError("Expected buffered reads");
            }

            @Override
            public int read(byte[] buffer) throws IOException {
                if (sent) {
                    throw new IOException("Client disconnected");
                }
                sent = true;
                buffer[0] = 99;
                return 1;
            }
        }), 503, "STORAGE_UNAVAILABLE");
        assertThat(record(reservation.id()).status()).isEqualTo(Status.RESERVED);
        assertThat(partPath(reservation)).doesNotExist();
        assertThat(usage()).isEqualTo(new Usage(1, bytes.length));

        try (var pool = Executors.newSingleThreadExecutor()) {
            CountDownLatch reading = new CountDownLatch(1);
            CountDownLatch resume = new CountDownLatch(1);
            var pending = pool.submit(() -> media.upload(OWNER, reservation.id(), bytes.length, () -> {
                reading.countDown();
                await(resume);
                return new ByteArrayInputStream(bytes);
            }));
            try {
                await(reading);
                assertError(() -> media.upload(OWNER, reservation.id(), bytes.length, () -> {
                    throw new AssertionError("Concurrent request body was opened");
                }), 409, "UPLOAD_IN_PROGRESS");
            } finally {
                resume.countDown();
            }
            assertThat(pending.get(10, TimeUnit.SECONDS).status()).isEqualTo(Status.READY);
        }
        assertThat(Files.readAllBytes(finalPath(record(reservation.id())))).isEqualTo(bytes);
    }

    @Test
    void sweepsExpiredReservationStaleUploadAndOldUnattachedReady() throws Exception {
        // AT-M14, AT-M16
        MediaRecord oldReady = ready(32);
        MediaRecord reserved = reserve(32);
        MediaRecord uploading = interruptedByCrash(32);
        clock.advance(Duration.ofHours(25));
        media.sweep();
        assertThat(record(reserved.id()).status()).isEqualTo(Status.EXPIRED);
        assertThat(record(uploading.id()).status()).isEqualTo(Status.EXPIRED);
        assertThat(record(oldReady.id()).status()).isEqualTo(Status.DELETED);
        assertThat(partPath(uploading)).doesNotExist();
        assertThat(finalPath(oldReady)).doesNotExist();
        assertThat(usage()).isEqualTo(new Usage(0, 0));
    }

    @Test
    void sweeperProcessesOtherMediaAndOrphansDespiteMissingUsageRow(CapturedOutput output) throws Exception {
        MediaRecord broken = media.reserve(OTHER, Tier.LEARNER, "broken.mp4", 32, "video/mp4").media();
        MediaRecord healthy = reserve(32);
        jdbc.update("DELETE FROM listening_user_usage WHERE user_id = ?", OTHER);
        clock.advance(Duration.ofMinutes(31));
        Path orphan = Files.write(root.resolve("tmp").resolve(UUID.randomUUID() + ".part"), new byte[]{1});
        Files.setLastModifiedTime(orphan, FileTime.from(clock.instant().minus(Duration.ofDays(2))));

        assertThatCode(media::sweep).doesNotThrowAnyException();
        assertThat(record(broken.id()).status()).isEqualTo(Status.RESERVED);
        assertThat(record(healthy.id()).status()).isEqualTo(Status.EXPIRED);
        assertThat(record(healthy.id()).purgedAt()).isNotNull();
        assertThat(usage()).isEqualTo(new Usage(0, 0));
        assertThat(output.getAll()).contains("Orphaned Listening media part is older than 24 hours");
        assertThat(orphan).exists();
    }

    @Test
    void sweeperProcessesOtherPurgesDespiteRuntimeFailure() throws Exception {
        MediaRecord broken = ready(32);
        MediaRecord healthy = ready(32);
        doThrow(new IOException("Fixture purge failure")).when(storage).purge(anyString());
        media.delete(OWNER, broken.id());
        media.delete(OWNER, healthy.id());
        doThrow(new IllegalStateException("Fixture purge runtime failure")).when(storage).purge(broken.storageKey());
        doCallRealMethod().when(storage).purge(healthy.storageKey());

        assertThatCode(media::sweep).doesNotThrowAnyException();
        assertThat(record(broken.id()).purgedAt()).isNull();
        assertThat(record(healthy.id()).purgedAt()).isNotNull();
        assertThat(finalPath(broken)).exists();
        assertThat(finalPath(healthy)).doesNotExist();
        assertThat(usage()).isEqualTo(new Usage(0, 0));
    }

    @Test
    void mineListsOnlyActiveMediaAndCountsTheSameRows() throws Exception {
        MediaRecord expired = reserve(32);
        clock.advance(Duration.ofMinutes(31));
        media.sweep();
        MediaRecord deleted = reserve(32);
        media.delete(OWNER, deleted.id());
        MediaRecord rejected = reserve(32);
        assertError(() -> media.upload(OWNER, rejected.id(), 33, InputStream::nullInputStream),
                400, "SIZE_MISMATCH");
        assertThat(List.of(record(expired.id()).status(), record(deleted.id()).status(), record(rejected.id()).status()))
                .containsExactly(Status.EXPIRED, Status.DELETED, Status.REJECTED);

        MediaRecord ready = ready(32);
        clock.advance(Duration.ofSeconds(1));
        MediaRecord uploading = interruptedByCrash(32);
        clock.advance(Duration.ofSeconds(1));
        MediaRecord reserved = reserve(32);
        media.reserve(OTHER, Tier.LEARNER, "other.mp4", 32, "video/mp4");

        mvc.perform(get(BASE + "/media/mine").header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].mediaId").value(reserved.id().toString()))
                .andExpect(jsonPath("$.items[1].mediaId").value(uploading.id().toString()))
                .andExpect(jsonPath("$.items[2].mediaId").value(ready.id().toString()));
        mvc.perform(get(BASE + "/media/mine").param("page", "1").header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void deletesReadyMediaAndRefundsAfterSuccessfulPurge() throws Exception {
        // AT-M15, AT-P16
        MediaRecord ready = ready(32);
        Cookie token = playbackCookie(ready.id());
        mvc.perform(delete(mediaUrl(ready.id())).header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isNoContent());
        assertThat(record(ready.id()).status()).isEqualTo(Status.DELETED);
        assertThat(record(ready.id()).purgedAt()).isNotNull();
        assertThat(finalPath(ready)).doesNotExist();
        assertThat(usage()).isEqualTo(new Usage(0, 0));
        mvc.perform(get(mediaUrl(ready.id()) + "/stream").cookie(token)).andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("MEDIA_UNAVAILABLE"));
    }

    @Test
    void sweeperLeavesUploadWithRecentHeartbeatIntact() throws Exception {
        // AT-M19: first read triggers heartbeat, then the upload stays active while the sweeper runs.
        MediaRecord reservation = reserve(32);
        CountDownLatch heartbeatWritten = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var pending = pool.submit(() -> media.upload(OWNER, reservation.id(), 32, () -> new InputStream() {
                private final ByteArrayInputStream bytes = new ByteArrayInputStream(mp4(32));
                private boolean sent;

                @Override
                public int read() {
                    throw new AssertionError("Expected buffered reads");
                }

                @Override
                public int read(byte[] target) {
                    if (!sent) {
                        clock.advance(Duration.ofSeconds(110));
                        sent = true;
                        return bytes.read(target, 0, target.length);
                    }
                    heartbeatWritten.countDown();
                    await(finish);
                    return -1;
                }
            }));
            try {
                await(heartbeatWritten);
                clock.advance(Duration.ofSeconds(110));
                media.sweep();
                assertThat(record(reservation.id()).status()).isEqualTo(Status.UPLOADING);
                assertThat(partPath(reservation)).exists();
                assertThat(usage()).isEqualTo(new Usage(1, 32));
            } finally {
                finish.countDown();
            }
            assertThat(pending.get(10, TimeUnit.SECONDS).status()).isEqualTo(Status.READY);
        }
    }

    @Test
    void staleSweeperWinnerPreventsUploadFromPublishingAndRefundsOnce() throws Exception {
        // AT-M20
        byte[] bytes = mp4(32);
        MediaRecord reservation = reserve(bytes.length);
        Path validationFixture = Files.write(root.resolve("validation-fixture.mp4"), bytes);
        CountDownLatch validating = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        doAnswer(invocation -> {
            validating.countDown();
            await(finish);
            return FileChannel.open(validationFixture);
        }).when(storage).openTemporary(reservation.storageKey());

        try (var pool = Executors.newSingleThreadExecutor()) {
            var pending = pool.submit(() -> assertError(() -> upload(reservation, bytes), 410, "RESERVATION_EXPIRED"));
            try {
                await(validating);
                clock.advance(Duration.ofSeconds(121));
                media.sweep();
            } finally {
                finish.countDown();
            }
            pending.get(10, TimeUnit.SECONDS);
        }
        assertThat(record(reservation.id()).status()).isEqualTo(Status.EXPIRED);
        assertThat(usage()).isEqualTo(new Usage(0, 0));
        assertThat(partPath(reservation)).doesNotExist();
        assertThat(finalPath(reservation)).doesNotExist();
    }

    @Test
    void uploadWinsAfterSweeperSelectsStaleCandidate() throws Exception {
        raceUploadCompletionAndSweep(true);
    }

    @Test
    void sweepWinsBeforeUploadCanLockForCompletion() throws Exception {
        raceUploadCompletionAndSweep(false);
    }

    private void raceUploadCompletionAndSweep(boolean uploadWins) throws Exception {
        CountDownLatch completionReached = new CountDownLatch(1);
        CountDownLatch candidateSelected = new CountDownLatch(1);
        CountDownLatch allowCompletion = new CountDownLatch(1);
        CountDownLatch allowSweep = new CountDownLatch(1);
        AtomicInteger uploadRowLocks = new AtomicInteger();
        var uploadJdbc = new JdbcTemplate(dataSource) {
            @Override
            public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
                if (sql.equals("SELECT * FROM listening_media WHERE media_id = ? FOR UPDATE")
                        && uploadRowLocks.incrementAndGet() == 2) {
                    completionReached.countDown();
                    await(allowCompletion);
                }
                return super.query(sql, mapper, args);
            }
        };
        var sweepJdbc = new JdbcTemplate(dataSource) {
            @Override
            public <T> List<T> queryForList(String sql, Class<T> type, Object... args) {
                List<T> result = super.queryForList(sql, type, args);
                if (sql.contains("heartbeat_at < ?") && !result.isEmpty()) {
                    candidateSelected.countDown();
                    await(allowSweep);
                }
                return result;
            }
        };
        storage = new DiskMediaStorage(root);
        var settings = new MediaSettings(new Limits(3, 100 * MIB, 300 * MIB),
                new Limits(20, 200 * MIB, 2048 * MIB), CAP, 0, Duration.ofMinutes(30), PLAYBACK_TTL,
                Duration.ofSeconds(10), Duration.ofSeconds(120), 5, 20);
        var uploader = new MediaService(new JdbcMediaRepository(uploadJdbc), storage, lessons, settings,
                new TransactionTemplate(new DataSourceTransactionManager(dataSource)), clock);
        var sweeper = new MediaService(new JdbcMediaRepository(sweepJdbc), storage, lessons, settings,
                new TransactionTemplate(new DataSourceTransactionManager(dataSource)), clock);
        var uploadMvc = MockMvcBuilders.standaloneSetup(new ListeningController(auth, uploader,
                        new MediaPlayback(uploader, repository, lessons),
                        new PlaybackToken(secret, JSON, clock, PLAYBACK_TTL), storage, settings))
                .addFilters(new ListeningUploadFilter()).setControllerAdvice(new ListeningErrors()).build();
        byte[] bytes = mp4(32);
        var reservation = uploader.reserve(OWNER, Tier.LEARNER, "race.mp4", bytes.length, "video/mp4").media();

        try (var pool = Executors.newFixedThreadPool(2)) {
            var uploading = pool.submit(() -> uploadMvc.perform(put(uploadUrl(reservation.id()))
                    .header(HttpHeaders.AUTHORIZATION, ownerJwt).content(bytes)));
            try {
                await(completionReached);
                clock.advance(Duration.ofSeconds(121));
                var sweeping = pool.submit(sweeper::sweep);
                await(candidateSelected);
                if (uploadWins) {
                    allowCompletion.countDown();
                    uploading.get(10, TimeUnit.SECONDS).andExpect(status().isOk())
                            .andExpect(jsonPath("$.status").value("READY"));
                    allowSweep.countDown();
                    sweeping.get(10, TimeUnit.SECONDS);
                } else {
                    allowSweep.countDown();
                    sweeping.get(10, TimeUnit.SECONDS);
                    allowCompletion.countDown();
                    uploading.get(10, TimeUnit.SECONDS).andExpect(status().isGone())
                            .andExpect(jsonPath("$.code").value("RESERVATION_EXPIRED"));
                }
            } finally {
                allowCompletion.countDown();
                allowSweep.countDown();
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_media", Long.class)).isEqualTo(1L);
        assertThat(partPath(reservation)).doesNotExist();
        if (uploadWins) {
            assertThat(record(reservation.id()).status()).isEqualTo(Status.READY);
            assertThat(usage()).isEqualTo(new Usage(1, bytes.length));
            assertThat(Files.readAllBytes(finalPath(reservation))).isEqualTo(bytes);
        } else {
            assertThat(record(reservation.id()).status()).isEqualTo(Status.EXPIRED);
            assertThat(record(reservation.id()).purgedAt()).isNotNull();
            assertThat(usage()).isEqualTo(new Usage(0, 0));
            assertThat(finalPath(reservation)).doesNotExist();
        }
    }

    @Test
    void simultaneousDeleteAndSweepRefundExactlyOnce() throws Exception {
        // AT-M21
        MediaRecord reservation = reserve(32);
        MediaRecord retained = ready(32);
        clock.advance(Duration.ofMinutes(31));
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var deleting = pool.submit(() -> {
                await(start);
                media.delete(OWNER, reservation.id());
            });
            var sweeping = pool.submit(() -> {
                await(start);
                media.sweep();
            });
            start.countDown();
            deleting.get(10, TimeUnit.SECONDS);
            sweeping.get(10, TimeUnit.SECONDS);
        }
        assertThat(record(reservation.id()).status()).isIn(Status.EXPIRED, Status.DELETED);
        assertThat(record(retained.id()).status()).isEqualTo(Status.READY);
        assertThat(usage()).isEqualTo(new Usage(1, 32));
    }

    @Test
    void repeatPutAfterReadyReturnsDetailsWithoutReadingBody() throws Exception {
        // AT-M23
        MediaRecord ready = ready(32);
        mvc.perform(get(mediaUrl(ready.id())).header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
        ListeningException failure = assertError(() -> media.upload(OWNER, ready.id(), -1, () -> {
            throw new AssertionError("Finalized request body was opened");
        }), 409, "MEDIA_ALREADY_FINALIZED");
        assertThat(failure.details().get("status")).isEqualTo(Status.READY);
        assertThat(failure.details().get("sizeBytes")).isEqualTo(32L);
        mvc.perform(put(uploadUrl(ready.id())).header(HttpHeaders.AUTHORIZATION, ownerJwt)
                        .contentType("multipart/form-data; boundary=fixture").content(mp4(32)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEDIA_ALREADY_FINALIZED"));
    }

    @Test
    void subtractsPendingReservationsFromUsableDiskSpace() throws Exception {
        // AT-M25
        doReturn(MIN_FREE + 40).when(storage).usableSpace();
        reserve(32);
        storageFull("DISK_FREE");
        assertThat(usage()).isEqualTo(new Usage(1, 32));
    }

    @Test
    void failedPurgeBacklogBlocksReservationsUntilCleanupSucceeds() throws Exception {
        // AT-M26
        configure(CAP, 2, 1);
        doThrow(new IOException("private directory")).when(storage).purge(anyString());
        List<MediaRecord> reservations = List.of(reserve(32), reserve(32));
        reservations.forEach(record -> media.delete(OWNER, record.id()));
        media.sweep();
        for (MediaRecord reservation : reservations) {
            assertThat(record(reservation.id()).purgedAt()).isNull();
            assertThat(jdbc.queryForObject("SELECT purge_error FROM listening_media WHERE media_id = ?", String.class,
                    reservation.id())).isEqualTo("DELETE_FAILED");
        }
        storageFull("CLEANUP_BACKLOG");
        doCallRealMethod().when(storage).purge(anyString());
        media.sweep();
        assertThat(reserveHttp(ownerJwt, 32).getStatus()).isEqualTo(201);
        assertThat(usage()).isEqualTo(new Usage(1, 32));
    }

    @Test
    void unavailableStorageReturns503WithoutChangingQuota() throws Exception {
        // AT-M27
        doThrow(new IOException("private directory")).when(storage).usableSpace();
        var response = reserveHttp(ownerJwt, 32);
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(json(response).path("code").asText()).isEqualTo("STORAGE_UNAVAILABLE");
        assertThat(response.getContentAsString()).doesNotContain("private directory");
        assertThat(repository.countOwned(OWNER)).isZero();
        assertThat(usage()).isEqualTo(new Usage(0, 0));
    }

    @Test
    void startupRecoveryExpiresCrashedUploadButLeavesOrphanPart(CapturedOutput output) throws Exception {
        // AT-M28
        MediaRecord uploading = interruptedByCrash(32);
        jdbc.update("UPDATE listening_media SET heartbeat_at = '2000-01-01T00:00:00Z' WHERE media_id = ?", uploading.id());
        Path orphan = Files.write(root.resolve("tmp").resolve(UUID.randomUUID() + ".part"), new byte[]{1});
        Files.setLastModifiedTime(orphan, FileTime.from(Instant.now().minus(Duration.ofDays(2))));
        try (var context = startContent(true)) {
            assertThat(context.getBean(MediaSweeper.class)).isNotNull();
            assertThat(context.getBean(ListeningUploadFilter.class).getOrder())
                    .isLessThan(context.getBean(OrderedFormContentFilter.class).getOrder());
            assertThat(record(uploading.id()).status()).isEqualTo(Status.EXPIRED);
            assertThat(record(uploading.id()).purgedAt()).isNotNull();
            assertThat(usage()).isEqualTo(new Usage(0, 0));
            assertThat(partPath(uploading)).doesNotExist();
            assertThat(orphan).exists();
            assertThat(output.getAll()).contains("Orphaned Listening media part is older than 24 hours");
        }
    }


    @Test
    void playbackSetsCookieAndStreamsHeadersBodyAndRangesWithoutLoggingCredential(CapturedOutput output)
            throws Exception {
        // AT-P01, AT-P03 through AT-P09, AT-P17, AT-P20
        byte[] bytes = mp4(2048);
        MediaRecord reservation = reserve(bytes.length);
        upload(reservation, bytes);
        UUID id = reservation.id();
        String url = mediaUrl(id) + "/stream";
        var response = mvc.perform(post(mediaUrl(id) + "/playback").header(HttpHeaders.AUTHORIZATION, ownerJwt)
                        .header("X-Forwarded-Proto", "https"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sourceType").value("UPLOAD"))
                .andExpect(jsonPath("$.stream.credential").value("COOKIE"))
                .andExpect(jsonPath("$.stream.url").value(url)).andReturn().getResponse();
        Cookie cookie = responseCookie(response);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).contains("HttpOnly", "SameSite=Strict", "Secure",
                "Max-Age=300", "Path=" + mediaUrl(id) + "/");
        assertThat(response.getContentAsString()).doesNotContain(cookie.getValue(), secret);
        String etag = "\"" + record(id).sha256().substring(0, 16) + "\"";
        mvc.perform(get(url).cookie(cookie)).andExpect(status().isOk())
                .andExpect(content().bytes(bytes)).andExpect(header().string(HttpHeaders.ACCEPT_RANGES, "bytes"))
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "video/mp4"))
                .andExpect(header().string(HttpHeaders.ETAG, etag))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", "sandbox; default-src 'none'"))
                .andExpect(header().string("Cross-Origin-Resource-Policy", "same-origin"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "private, no-cache"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"video.mp4\""));
        range(url, cookie, bytes, "bytes=0-1023", 0, 1023);
        range(url, cookie, bytes, "bytes=-500", bytes.length - 500, bytes.length - 1);
        range(url, cookie, bytes, "bytes=1000-", 1000, bytes.length - 1);
        mvc.perform(head(url).cookie(cookie)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_LENGTH, Integer.toString(bytes.length)))
                .andExpect(content().bytes(new byte[0]));
        mvc.perform(get(url).cookie(cookie).header(HttpHeaders.RANGE, "bytes=2048-"))
                .andExpect(status().isRequestedRangeNotSatisfiable())
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes */2048"));
        mvc.perform(get(url).cookie(cookie).header(HttpHeaders.RANGE, "bytes=0-10,20-30"))
                .andExpect(status().isRequestedRangeNotSatisfiable())
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes */2048"));
        mvc.perform(get(url).cookie(cookie).header(HttpHeaders.RANGE, "abc"))
                .andExpect(status().isOk()).andExpect(content().bytes(bytes));
        mvc.perform(get(url).cookie(cookie).header(HttpHeaders.RANGE, "bytes=0-1").header(HttpHeaders.IF_RANGE, "\"old\""))
                .andExpect(status().isOk()).andExpect(content().bytes(bytes))
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_RANGE))
                .andExpect(header().string(HttpHeaders.CONTENT_LENGTH, Integer.toString(bytes.length)));
        assertThat(output.getAll()).doesNotContain(cookie.getValue(), secret);
    }

    @Test
    void streamsMp4ContainingHtmlWithSandboxAndNoSniff() throws Exception {
        byte[] bytes = mp4(2048);
        byte[] html = "<html><body>Listening fixture</body></html>".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(html, 0, bytes, bytes.length - html.length, html.length);
        var reservation = reserve(bytes.length);
        mvc.perform(put(uploadUrl(reservation.id())).header(HttpHeaders.AUTHORIZATION, ownerJwt).content(bytes))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));

        mvc.perform(get(mediaUrl(reservation.id()) + "/stream").cookie(playbackCookie(reservation.id())))
                .andExpect(status().isOk()).andExpect(content().bytes(bytes))
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "video/mp4"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", "sandbox; default-src 'none'"));
    }

    @Test
    void rejectsJwtOnlyAndCredentialFromAnotherMedia() throws Exception {
        // AT-P02, AT-P10, AT-P18
        MediaRecord first = ready(32);
        MediaRecord second = ready(32);
        Cookie token = playbackCookie(first.id());
        String url = mediaUrl(second.id()) + "/stream";
        mvc.perform(get(url)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("PLAYBACK_CREDENTIAL_INVALID"));
        mvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, ownerJwt)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("PLAYBACK_CREDENTIAL_INVALID"));
        mvc.perform(get(url).cookie(new Cookie(cookieName(second.id()), token.getValue())))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("PLAYBACK_CREDENTIAL_INVALID"));
    }

    @Test
    void rejectsPreviewAfterMediaIsAttached() throws Exception {
        // AT-P25
        MediaRecord record = ready(32);
        Cookie cookie = playbackCookie(record.id());
        Instant now = clock.instant();
        lessons.insert(new Lesson(UUID.randomUUID(), OWNER, "PRIVATE", LessonAccessPort.LessonPlaybackState.PUBLISHED,
                new Lesson.Metadata("Attached media", null, null, null),
                new Lesson.Source(Lesson.SourceType.UPLOAD, record.id(), null, null, null), null, now,
                0, now, now, now));
        mvc.perform(get(mediaUrl(record.id()) + "/stream").cookie(cookie)).andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("MEDIA_UNAVAILABLE"));
        mvc.perform(post(mediaUrl(record.id()) + "/playback").header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEDIA_ATTACHED"));
        mvc.perform(delete(mediaUrl(record.id())).header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEDIA_IN_USE"));
    }

    @Test
    void rejectsSignedCookieForUnsupportedKindAndExpiresPreviewAtBoundary() throws Exception {
        // AT-P12, AT-P26
        MediaRecord reservation = ready(32);
        UUID id = reservation.id();
        var cookie = playbackCookie(id);
        long now = clock.instant().getEpochSecond();
        var wrongKind = new PlaybackToken.Claims(id, UUID.randomUUID(), "PREVIEW_DRAFT", OWNER,
                now, now + 300, UUID.randomUUID());
        var wrong = new Cookie(cookieName(id), sign("v1." + base64(JSON.writeValueAsBytes(wrongKind)), secret));
        String url = mediaUrl(id) + "/stream";
        mvc.perform(get(url).cookie(wrong)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("PLAYBACK_CREDENTIAL_INVALID"));
        clock.advance(PLAYBACK_TTL);
        mvc.perform(get(url).cookie(cookie)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("PLAYBACK_EXPIRED"));
    }

    @Test
    void revokesCookieWithSamePathAndZeroAge() throws Exception {
        // AT-P27
        UUID id = ready(32).id();
        Cookie cookie = playbackCookie(id);
        var response = mvc.perform(delete(mediaUrl(id) + "/playback").header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isNoContent()).andReturn().getResponse();
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith(cookie.getName() + "=;")
                .contains("Path=" + mediaUrl(id) + "/", "Max-Age=0");
    }

    @Test
    void revokesCookieForNonOwnerAndUnknownMediaWithoutOracle() throws Exception {
        UUID id = ready(32).id();
        Cookie cookie = playbackCookie(id);
        var nonOwnerResponse = mvc.perform(delete(mediaUrl(id) + "/playback")
                        .header(HttpHeaders.AUTHORIZATION, otherJwt))
                .andExpect(status().isNoContent()).andReturn().getResponse();
        assertThat(nonOwnerResponse.getHeader(HttpHeaders.SET_COOKIE)).startsWith(cookie.getName() + "=;")
                .contains("Path=" + mediaUrl(id) + "/", "Max-Age=0");

        UUID missingId = UUID.randomUUID();
        var missingResponse = mvc.perform(delete(mediaUrl(missingId) + "/playback")
                        .header(HttpHeaders.AUTHORIZATION, otherJwt))
                .andExpect(status().isNoContent()).andReturn().getResponse();
        assertThat(missingResponse.getHeader(HttpHeaders.SET_COOKIE))
                .contains("Path=" + mediaUrl(missingId) + "/", "Max-Age=0");

        mvc.perform(delete(mediaUrl(id) + "/playback")).andExpect(status().isUnauthorized());
        mvc.perform(delete(BASE + "/media/not-a-uuid/playback").header(HttpHeaders.AUTHORIZATION, otherJwt))
                .andExpect(status().isBadRequest());
    }

    @Test
    void contentStartsWithListeningDisabledAndServesLegacyQuiz() throws Exception {
        // AT-C01
        try (var context = startContent(false)) {
            assertThat(context.getBeansOfType(MediaService.class)).isEmpty();
            assertThat(context.getBeansOfType(MediaSweeper.class)).isEmpty();
            MockMvc app = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).build();
            app.perform(get(BASE + "/quota")).andExpect(status().isNotFound());
            app.perform(post(BASE + "/media/uploads").header(HttpHeaders.AUTHORIZATION, ownerJwt))
                    .andExpect(status().isNotFound());
            app.perform(get("/ms/v1/contents/quizzes/11111111-1111-1111-1111-111111111111"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.quiz.id").value("11111111-1111-1111-1111-111111111111"));
        }
    }

    private ConfigurableApplicationContext startContent(boolean enabled) {
        return new SpringApplicationBuilder(ContentApplication.class)
                .initializers(context -> context.getEnvironment().getPropertySources().addFirst(
                        new MapPropertySource("listening-test", Map.of(
                                "spring.datasource.url", dataSource.getUrl(),
                                "spring.datasource.username", dataSource.getUsername(),
                                "spring.datasource.password", dataSource.getPassword(),
                                "spring.flyway.schemas", schema,
                                "server.port", "0",
                                "auth.jwt-secret", jwtSecret,
                                "services.internal-key", signingKey(),
                                "listening.enabled", Boolean.toString(enabled),
                                "listening.media-dir", enabled ? root.toString() : root.resolve("absent").toString(),
                                "listening.media-signing-key", enabled ? secret : ""))))
                .run();
    }

    private MediaRecord reserve(long declared) {
        return media.reserve(OWNER, Tier.LEARNER, "test.mp4", declared, "video/mp4").media();
    }

    private MediaRecord record(UUID id) {
        return repository.find(id, false).orElseThrow();
    }

    private MediaRecord ready(int size) {
        MediaRecord reservation = reserve(size);
        upload(reservation, mp4(size));
        return record(reservation.id());
    }

    private MediaRecord interruptedByCrash(int size) throws IOException {
        MediaRecord reservation = reserve(size);
        assertThat(repository.begin(reservation.id(), clock.instant())).isTrue();
        try (var output = storage.openUpload(reservation.storageKey())) {
            output.write(1);
        }
        return record(reservation.id());
    }

    private MediaService.UploadResult upload(MediaRecord reservation, byte[] bytes) {
        return media.upload(OWNER, reservation.id(), bytes.length, () -> new ByteArrayInputStream(bytes));
    }

    private Usage usage() {
        return repository.account(OWNER).usage();
    }

    private Path partPath(MediaRecord record) {
        return root.resolve("tmp").resolve(record.storageKey() + ".part");
    }

    private Path finalPath(MediaRecord record) {
        return root.resolve("media").resolve(record.storageKey().substring(0, 2))
                .resolve(record.storageKey() + ".mp4");
    }

    private MockHttpServletResponse reserveHttp(String auth, long size) throws Exception {
        return reserveHttp(auth, size, "test.mp4");
    }

    private MockHttpServletResponse reserveHttp(String auth, long size, String name) throws Exception {
        var request = post(BASE + "/media/uploads").contentType("application/json")
                .content(JSON.writeValueAsBytes(Map.of("fileName", name, "sizeBytes", size, "contentType", "video/mp4")));
        if (auth != null) {
            request.header(HttpHeaders.AUTHORIZATION, auth);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private void storageFull(String reason) throws Exception {
        var response = reserveHttp(ownerJwt, 32);
        assertThat(response.getStatus()).isEqualTo(507);
        assertThat(json(response).path("code").asText()).isEqualTo("STORAGE_FULL");
        assertThat(json(response).at("/details/reason").asText()).isEqualTo(reason);
    }

    private Cookie playbackCookie(UUID id) throws Exception {
        return responseCookie(mvc.perform(post(mediaUrl(id) + "/playback").header(HttpHeaders.AUTHORIZATION, ownerJwt))
                .andExpect(status().isOk()).andReturn().getResponse());
    }

    private static Cookie responseCookie(MockHttpServletResponse response) {
        String nameValue = response.getHeader(HttpHeaders.SET_COOKIE).split(";", 2)[0];
        int separator = nameValue.indexOf('=');
        return new Cookie(nameValue.substring(0, separator), nameValue.substring(separator + 1));
    }

    private void range(String url, Cookie cookie, byte[] bytes, String range, int start, int end) throws Exception {
        mvc.perform(get(url).cookie(cookie).header(HttpHeaders.RANGE, range)).andExpect(status().isPartialContent())
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + bytes.length))
                .andExpect(content().bytes(Arrays.copyOfRange(bytes, start, end + 1)));
    }

    private static String mediaUrl(UUID id) {
        return BASE + "/media/" + id;
    }

    private static String uploadUrl(UUID id) {
        return BASE + "/media/uploads/" + id + "/content";
    }

    private static String cookieName(UUID id) {
        return "lmt_" + id.toString().replace("-", "");
    }

    private static JsonNode json(MockHttpServletResponse response) {
        return JSON.readTree(response.getContentAsByteArray());
    }

    private static ListeningException assertError(Runnable call, int status, String code) {
        ListeningException failure = Assertions.assertThrows(ListeningException.class, call::run);
        assertThat(failure.status()).isEqualTo(status);
        assertThat(failure.code()).isEqualTo(code);
        return failure;
    }

    @Test
    void acceptsTraversalFileNameOverHttpAndSanitizesWithoutWritingOutsideRoot() throws Exception {
        // AT-M09
        Path normalizedRoot = root.toAbsolutePath().normalize();
        java.util.Set<Path> parentEntriesBefore;
        try (var before = Files.list(normalizedRoot.getParent())) {
            parentEntriesBefore = before.collect(java.util.stream.Collectors.toSet());
        }
        var reserved = mvc.perform(post("/ms/v1/contents/listening/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, ownerJwt)
                        .contentType("application/json")
                        .content("{\"fileName\":\"../../etc/passwd.mp4\",\"contentType\":\"video/mp4\",\"sizeBytes\":32}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse();
        UUID id = UUID.fromString(JSON.readTree(reserved.getContentAsString()).path("mediaId").asText());
        mvc.perform(put(uploadUrl(id))
                        .header(HttpHeaders.AUTHORIZATION, ownerJwt)
                        .contentType("video/mp4")
                        .content(mp4(32)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));
        MediaRecord saved = record(id);
        assertThat(saved.originalName()).isEqualTo("passwd.mp4");
        assertThat(saved.originalName()).doesNotContain("..", "/", "\\");
        Path stored = finalPath(saved).toAbsolutePath().normalize();
        assertThat(stored).exists();
        assertThat(stored.startsWith(normalizedRoot)).isTrue();
        assertThat(normalizedRoot.resolve("../../etc/passwd.mp4").normalize()).doesNotExist();
        try (var after = Files.list(normalizedRoot.getParent())) {
            assertThat(after.collect(java.util.stream.Collectors.toSet())).isEqualTo(parentEntriesBefore);
        }
    }

    @Test
    void rejectsPreV4JwtWithoutPermissionsOnMediaUploadReservation() throws Exception {
        // AT-A01: JWT issued before Identity V4 migration lacks permissions claim entirely
        String preV4Jwt = preV4LearnerBearer(OWNER);
        mvc.perform(post("/ms/v1/contents/listening/media/uploads")
                        .header(HttpHeaders.AUTHORIZATION, preV4Jwt)
                        .contentType("application/json")
                        .content("{\"fileName\":\"video.mp4\",\"contentType\":\"video/mp4\",\"sizeBytes\":32}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(usage()).isEqualTo(new Usage(0, 0));
    }

    private String bearer(List<String> permissions) throws Exception {
        return learnerBearer(OWNER, permissions);
    }

    private String mediaWriter(UUID subject, String role) throws Exception {
        return role.equals("LEARNER") ? learnerBearer(subject, List.of("listening:private:write"))
                : "Bearer " + auth.issue(subject, role);
    }

    private String learnerBearer(UUID subject, List<String> permissions) throws Exception {
        long now = Instant.now().getEpochSecond();
        String claims = base64(JSON.writeValueAsBytes(Map.of("iss", "toeic-identity", "aud", "toeic-services",
                "sub", subject.toString(), "roles", List.of("LEARNER"), "permissions", permissions, "iat", now, "exp", now + 1800)));
        String header = base64(JSON.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        return "Bearer " + sign(header + "." + claims, jwtSecret);
    }

    private String preV4LearnerBearer(UUID subject) throws Exception {
        long now = Instant.now().getEpochSecond();
        String claims = base64(JSON.writeValueAsBytes(Map.of("iss", "toeic-identity", "aud", "toeic-services",
                "sub", subject.toString(), "roles", List.of("LEARNER"), "iat", now, "exp", now + 1800)));
        String header = base64(JSON.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        return "Bearer " + sign(header + "." + claims, jwtSecret);
    }

    private static String sign(String body, String key) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return body + "." + base64(mac.doFinal(body.getBytes(StandardCharsets.US_ASCII)));
    }

    private static String base64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).as("concurrent test rendezvous").isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
