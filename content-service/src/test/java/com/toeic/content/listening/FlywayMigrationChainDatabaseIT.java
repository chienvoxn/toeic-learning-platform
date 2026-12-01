package com.toeic.content.listening;

import static com.toeic.content.listening.ListeningTestFixtures.signingKey;
import static com.toeic.content.listening.entrypoints.ListeningController.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.listening.adapters.DiskMediaStorage;
import com.toeic.content.listening.adapters.PlaybackToken;
import com.toeic.content.listening.core.LessonService;
import com.toeic.content.listening.core.MediaQuota.Limits;
import com.toeic.content.listening.core.MediaService;
import com.toeic.content.listening.core.MediaSettings;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker;
import com.toeic.content.listening.data.JdbcLessonRepository;
import com.toeic.content.listening.data.JdbcMediaRepository;
import com.toeic.content.listening.entrypoints.LessonController;
import com.toeic.content.listening.entrypoints.ListeningErrors;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class FlywayMigrationChainDatabaseIT {
    private static final String LESSONS = BASE + "/lessons";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path MIGRATION_DIR = Path.of("src/main/resources/db/migration");

    private record BaselineEntry(String version, String description, int checksum) {}

    // Baseline V1..V7 tại SHA 410ebb80 (đã xác nhận khớp flyway_schema_history trên PostgreSQL CI)
    private static final List<BaselineEntry> BASELINE_V1_V7 = List.of(
            new BaselineEntry("1", "content", -897852672),
            new BaselineEntry("2", "quizzes", -1298410666),
            new BaselineEntry("3", "quiz authoring", -734453912),
            new BaselineEntry("4", "toeic domain normalization", -1105345327),
            new BaselineEntry("5", "listening media", -1570457466),
            new BaselineEntry("6", "listening lessons", 900931596),
            new BaselineEntry("7", "listening moderation", -1298418015)
    );

    private static String url;
    private static String user;
    private static String password;
    private static final List<String> CREATED_SCHEMAS = new java.util.ArrayList<>();

    @BeforeAll
    static void requireDatabase() {
        url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        assertThat(url).as("TOEIC_CONTENT_TEST_DB_URL must be set for FlywayMigrationChainDatabaseIT").isNotBlank();
        assertThat(user).as("TOEIC_CONTENT_TEST_DB_USER must be set for FlywayMigrationChainDatabaseIT").isNotBlank();
        assertThat(password).as("TOEIC_CONTENT_TEST_DB_PASSWORD must be set for FlywayMigrationChainDatabaseIT").isNotNull();
        assertThat(url).as("Use a loopback PostgreSQL phase3b_* test database")
                .matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
    }

    @AfterAll
    static void cleanupSchemas() {
        if (url == null || user == null || password == null) {
            return;
        }
        JdbcTemplate rootJdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        for (String schema : CREATED_SCHEMAS) {
            rootJdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private static String newSchema() {
        String schema = "flyway_chain_content_" + UUID.randomUUID().toString().replace("-", "");
        CREATED_SCHEMAS.add(schema);
        return schema;
    }

    private static JdbcTemplate jdbcForSchema(String schema) {
        return new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password));
    }

    @Test
    void emptyDatabaseMigratesFullChainAndMatchesBaseline() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        JdbcTemplate jdbc = jdbcForSchema(schema);
        List<Map<String, Object>> history = jdbc.queryForList(
                "SELECT version, description, checksum, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");

        assertThat(history).hasSize(8);
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isEqualTo(true));
        for (int i = 0; i < BASELINE_V1_V7.size(); i++) {
            BaselineEntry expected = BASELINE_V1_V7.get(i);
            Map<String, Object> actual = history.get(i);
            assertThat(actual.get("version")).isEqualTo(expected.version());
            assertThat(actual.get("description")).isEqualTo(expected.description());
            assertThat(((Number) actual.get("checksum")).intValue())
                    .as("Checksum mismatch for V%s (%s)", expected.version(), expected.description())
                    .isEqualTo(expected.checksum());
        }
        assertThat(history.get(7).get("version")).isEqualTo("8");
        assertThat(history.get(7).get("description")).isEqualTo("listening exercises");
    }

    @Test
    void upgradeFromV7PreservesExistingDataAndExposesNoExercisesOnCatalogLesson(@TempDir Path mediaRoot) throws Exception {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).target("7").load().migrate();

        JdbcTemplate jdbc = jdbcForSchema(schema);
        List<Map<String, Object>> beforeHistory = jdbc.queryForList(
                "SELECT version, description, checksum, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");
        assertThat(beforeHistory).hasSize(7);

        UUID ownerId = UUID.randomUUID();
        UUID privateLessonId = UUID.randomUUID();
        UUID catalogLessonId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-01T00:00:00Z");

        jdbc.update("""
                INSERT INTO listening_lessons (
                    lesson_id, owner_user_id, scope, status, source_type, youtube_video_id,
                    title, description, topic, level, rights_confirmed_at, version, created_at, updated_at, published_at
                ) VALUES (?, ?, 'PRIVATE', 'PUBLISHED', 'YOUTUBE', 'dQw4w9WgXcQ',
                    'Private V7 Lesson', 'desc', 'OFFICE', 'B1', ?, 1, ?, ?, ?)
                """, privateLessonId, ownerId, java.sql.Timestamp.from(now), java.sql.Timestamp.from(now),
                java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));

        jdbc.update("""
                INSERT INTO listening_lessons (
                    lesson_id, owner_user_id, scope, status, source_type, youtube_video_id,
                    title, description, topic, level, rights_confirmed_at, version, created_at, updated_at, published_at
                ) VALUES (?, ?, 'CATALOG', 'PUBLISHED', 'YOUTUBE', 'M7lc1UVf-VE',
                    'Catalog V7 Lesson', 'desc', 'OFFICE', 'B1', ?, 1, ?, ?, ?)
                """, catalogLessonId, ownerId, java.sql.Timestamp.from(now), java.sql.Timestamp.from(now),
                java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));

        // Nâng cấp từ V7 lên mới nhất (chỉ áp V8)
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        List<Map<String, Object>> afterHistory = jdbc.queryForList(
                "SELECT version, description, checksum, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");
        assertThat(afterHistory).hasSize(8);
        for (int i = 0; i < 7; i++) {
            assertThat(afterHistory.get(i)).isEqualTo(beforeHistory.get(i));
        }
        assertThat(afterHistory.get(7).get("version")).isEqualTo("8");
        assertThat(afterHistory.get(7).get("success")).isEqualTo(true);

        // Dữ liệu cũ nguyên vẹn
        Integer count = jdbc.queryForObject("SELECT count(*) FROM listening_lessons", Integer.class);
        assertThat(count).isEqualTo(2);

        // Kiểm tra hành vi DTO exercise qua đường thật của LessonController
        DriverManagerDataSource ds = new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password);
        DataSourceTransactionManager txManager = new DataSourceTransactionManager(ds);
        TransactionTemplate writes = new TransactionTemplate(txManager);
        TransactionTemplate reads = new TransactionTemplate(txManager);
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

        MediaSettings settings = new MediaSettings(new Limits(3, 1024, 3072), new Limits(20, 1024, 20480),
                1_048_576, 0, Duration.ofMinutes(30), Duration.ofMinutes(5), Duration.ofSeconds(10),
                Duration.ofSeconds(120), 5, 20);
        JdbcLessonRepository lessons = new JdbcLessonRepository(jdbc);
        JdbcMediaRepository mediaRepo = new JdbcMediaRepository(jdbc);
        DiskMediaStorage storage = new DiskMediaStorage(mediaRoot);
        ListeningTestFixtures.TestClock clock = new ListeningTestFixtures.TestClock();
        MediaService media = new MediaService(mediaRepo, storage, lessons, settings, writes, clock);
        PlaybackToken tokens = new PlaybackToken(signingKey(), JSON, clock, settings.playbackTtl());
        LessonService lessonService = new LessonService(lessons, lessons, mediaRepo, media,
                id -> new YoutubeVideoStatusChecker.Result(true, null), true, 50, 200, 20,
                writes, reads, clock);
        TokenService auth = new TokenService(signingKey(), JSON);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new LessonController(auth, lessonService, tokens, settings, signingKey()))
                .setControllerAdvice(new ListeningErrors())
                .build();

        String learnerToken = "Bearer " + auth.issue(UUID.randomUUID(), "LEARNER");
        mvc.perform(get(LESSONS + "/" + catalogLessonId).header("Authorization", learnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exercises.available").value(false));
        mvc.perform(get(LESSONS).header("Authorization", learnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].hasExercises").value(false));
    }

    @Test
    void tamperedMigrationChecksumFailsValidation(@TempDir Path tempMigrations) throws IOException {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        copyMigrations(tempMigrations);
        Path v1 = tempMigrations.resolve("V1__content.sql");
        Files.writeString(v1, Files.readString(v1) + "\n-- tampered checksum\n");

        Flyway tampered = Flyway.configure()
                .dataSource(url, user, password)
                .schemas(schema)
                .locations("filesystem:" + tempMigrations)
                .load();

        assertThatThrownBy(tampered::validate).isInstanceOf(FlywayException.class);
    }

    @Test
    void missingAppliedMigrationFailsValidation(@TempDir Path tempMigrations) throws IOException {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        copyMigrations(tempMigrations);
        Files.delete(tempMigrations.resolve("V2__quizzes.sql"));

        Flyway missing = Flyway.configure()
                .dataSource(url, user, password)
                .schemas(schema)
                .locations("filesystem:" + tempMigrations)
                .load();

        assertThatThrownBy(missing::validate).isInstanceOf(FlywayException.class);
    }

    private static void copyMigrations(Path targetDir) throws IOException {
        try (var stream = Files.list(MIGRATION_DIR)) {
            for (Path file : stream.toList()) {
                if (Files.isRegularFile(file)) {
                    Files.copy(file, targetDir.resolve(file.getFileName()));
                }
            }
        }
    }
}
