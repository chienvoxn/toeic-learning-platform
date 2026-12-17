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
import org.springframework.dao.DuplicateKeyException;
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
    private static final List<BaselineEntry> BASELINE = List.of(
            new BaselineEntry("1", "content", -897852672),
            new BaselineEntry("2", "quizzes", -1298410666),
            new BaselineEntry("3", "quiz authoring", -734453912),
            new BaselineEntry("4", "toeic domain normalization", -1105345327),
            new BaselineEntry("5", "listening media", -1570457466),
            new BaselineEntry("6", "listening lessons", 900931596),
            new BaselineEntry("7", "listening moderation", -1298418015),
            new BaselineEntry("8", "listening exercises", 1897173931),
            new BaselineEntry("9", "content provenance", 941696806),
            new BaselineEntry("10", "import jobs", 496049101),
            new BaselineEntry("11", "import results dedupe release", -2006909835),
            new BaselineEntry("12", "content source metadata", -221324942),
            new BaselineEntry("13", "quiz media registry", -1318107008),
            new BaselineEntry("14", "structured exam sets", 2030665797)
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
        Flyway flyway = Flyway.configure().dataSource(url, user, password).schemas(schema).load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(BASELINE.size());
        flyway.validate();

        JdbcTemplate jdbc = jdbcForSchema(schema);
        assertThat(history(jdbc)).containsExactlyElementsOf(BASELINE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM content_sources", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM content_provenance", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_media", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_media_links", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exam_set", Long.class)).isZero();
    }

    @Test
    void upgradesFromV8ToV9AndV9ToV10PreserveExistingData() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).target("8").load().migrate();
        JdbcTemplate jdbc = jdbcForSchema(schema);
        UUID owner = UUID.randomUUID();
        UUID quiz = UUID.randomUUID();
        UUID media = UUID.randomUUID();
        jdbc.update("INSERT INTO toeic_quizzes (quiz_id, title, part, owner_user_id) VALUES (?, 'Legacy quiz', 5, ?)",
                quiz, owner);
        jdbc.update("""
                INSERT INTO toeic_questions
                    (question_id, quiz_id, prompt, option_a, option_b, option_c, option_d, correct_choice, explanation)
                VALUES (?, ?, 'Legacy question', 'A', 'B', 'C', 'D', 'A', 'Legacy explanation')
                """, UUID.randomUUID(), quiz);
        jdbc.update("""
                INSERT INTO listening_media
                    (media_id, owner_user_id, status, declared_size_bytes, size_bytes, sha256, original_name,
                     storage_key, faststart, created_at, updated_at, expires_at)
                VALUES (?, ?, 'READY', 32, 32, repeat('a', 64), 'legacy.mp4', 'legacy.mp4', true,
                        now(), now(), now() + interval '1 day')
                """, media, owner);
        jdbc.update("""
                INSERT INTO listening_lessons
                    (lesson_id, owner_user_id, scope, status, source_type, media_id, title, topic, level,
                     linked_quiz_id, rights_confirmed_at, created_at, updated_at, published_at)
                VALUES (?, ?, 'CATALOG', 'PUBLISHED', 'UPLOAD', ?, 'Legacy lesson', 'OFFICE', 'B1',
                        ?, now(), now(), now(), now())
                """, UUID.randomUUID(), owner, media, quiz);

        List<String> tables = List.of("toeic_quizzes", "toeic_questions", "listening_media", "listening_lessons");
        var beforeRows = tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + table)).toList();
        var beforeHistory = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");
        assertThat(history(jdbc)).containsExactlyElementsOf(BASELINE.subList(0, 8));

        Flyway v9 = Flyway.configure().dataSource(url, user, password).schemas(schema).target("9").load();
        assertThat(v9.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(history(jdbc)).containsExactlyElementsOf(BASELINE.subList(0, 9));
        assertThat(tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + table)).toList())
                .isEqualTo(beforeRows);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM content_sources", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM content_provenance", Long.class)).isZero();

        jdbc.update("""
                INSERT INTO content_sources (source_id, name, kind, url, revision, retrieved_at, license_spdx,
                    license_text_sha256, attribution, approval_ref, approved_at)
                VALUES ('fixture', 'Fixture', 'DATASET', 'https://example.test', '1', now(), 'CC0-1.0',
                    repeat('a', 64), 'Fixture', 'fixture-approval', now())
                """);
        jdbc.update("""
                INSERT INTO content_provenance (resource_type, resource_id, source_id, source_item_id, content_hash,
                    third_party, transforms)
                VALUES ('QUIZ', ?, 'fixture', 'quiz-1', repeat('b', 64), true, '{}'::jsonb)
                """, quiz);
        var sources = jdbc.queryForList("SELECT * FROM content_sources");
        var provenance = jdbc.queryForList("SELECT * FROM content_provenance");
        var v9History = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");
        assertThat(v9History.subList(0, beforeHistory.size())).isEqualTo(beforeHistory);

        Flyway flyway = Flyway.configure().dataSource(url, user, password).schemas(schema).target("10").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        flyway.validate();

        assertThat(history(jdbc)).containsExactlyElementsOf(BASELINE.subList(0, 10));
        var afterHistory = jdbc.queryForList("SELECT * FROM flyway_schema_history ORDER BY installed_rank");
        assertThat(afterHistory).hasSize(v9History.size() + 1);
        assertThat(afterHistory.subList(0, v9History.size())).isEqualTo(v9History);
        assertThat(tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + table)).toList())
                .isEqualTo(beforeRows);
        assertThat(jdbc.queryForList("SELECT * FROM content_sources")).isEqualTo(sources);
        assertThat(jdbc.queryForList("SELECT * FROM content_provenance")).isEqualTo(provenance);
        for (String table : List.of("import_jobs", "import_job_results", "import_media_ledger", "import_slots")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class)).isZero();
        }
    }

    @Test
    void upgradeFromV10PreservesImportRowsAndAllowsDedupeRelease() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).target("10").load().migrate();
        JdbcTemplate jdbc = jdbcForSchema(schema);
        UUID job = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID quiz = UUID.randomUUID();
        String insertJob = """
                INSERT INTO import_jobs (import_id, kind, owner_user_id, state, package_sha256,
                    package_bytes, expires_at)
                VALUES (?, 'EXAM', ?, ?, repeat('a', 64), 32, now() + interval '1 day')
                """;
        jdbc.update(insertJob, job, owner, "COMMITTED");
        jdbc.update("INSERT INTO import_job_results VALUES (?, 0, 'QUIZ', ?, 'DELETED')", job, quiz);
        var jobBefore = jdbc.queryForMap("SELECT * FROM import_jobs");
        var resultBefore = jdbc.queryForMap("SELECT * FROM import_job_results");

        Flyway flyway = Flyway.configure().dataSource(url, user, password).schemas(schema).target("11").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        flyway.validate();
        assertThat(history(jdbc)).containsExactlyElementsOf(BASELINE.subList(0, 11));
        var jobAfter = jdbc.queryForMap("SELECT * FROM import_jobs");
        var resultAfter = jdbc.queryForMap("SELECT * FROM import_job_results");
        assertThat(jobAfter).containsKey("dedupe_released_at");
        assertThat(jobAfter.remove("dedupe_released_at")).isNull();
        assertThat(jobAfter).isEqualTo(jobBefore);
        assertThat(resultAfter).containsKeys("title", "last_known_status");
        assertThat(resultAfter.remove("title")).isNull();
        assertThat(resultAfter.remove("last_known_status")).isNull();
        assertThat(resultAfter).isEqualTo(resultBefore);
        assertThat(jdbc.queryForObject("""
                SELECT indexdef FROM pg_indexes
                WHERE schemaname = current_schema() AND indexname = 'import_jobs_dedupe_uidx'
                """, String.class)).contains("UNIQUE INDEX", "dedupe_released_at IS NULL");
        assertThatThrownBy(() -> jdbc.update(insertJob, UUID.randomUUID(), owner, "UPLOADED"))
                .isInstanceOf(DuplicateKeyException.class);
        jdbc.update("UPDATE import_jobs SET dedupe_released_at = now() WHERE import_id = ?", job);
        assertThat(jdbc.update(insertJob, UUID.randomUUID(), owner, "UPLOADED")).isEqualTo(1);
    }

    @Test
    void upgradeFromV11PreservesExistingSourceValuesAndHidesLegacyMetadata() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).target("11").load().migrate();
        JdbcTemplate jdbc = jdbcForSchema(schema);
        jdbc.update("""
                INSERT INTO content_sources (source_id, name, kind, url, revision, retrieved_at, license_spdx,
                    license_text_sha256, attribution, approval_ref, approved_at)
                VALUES ('fictional@1', 'fictional', 'SYNTHETIC_TEST', '', '1',
                    '2020-06-01T00:00:00Z', 'CC0-1.0', repeat('a', 64), 'NONE', 'fixture-approval',
                    '2020-06-01T00:00:00Z')
                """);
        var original = jdbc.queryForMap("SELECT * FROM content_sources WHERE source_id = 'fictional@1'");
        UUID quiz = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO content_provenance (resource_type, resource_id, source_id, source_item_id,
                    content_hash, third_party, transforms, reviewed_by, reviewed_at)
                VALUES ('QUIZ', ?, 'fictional@1', 'fixture', repeat('b', 64), false, '[]',
                    ?, '2020-06-02T00:00:00Z')
                """, quiz, UUID.randomUUID());
        var provenance = jdbc.queryForMap("SELECT * FROM content_provenance WHERE resource_id = ?", quiz);

        Flyway flyway = Flyway.configure().dataSource(url, user, password).schemas(schema).target("12").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        flyway.validate();
        assertThat(history(jdbc)).containsExactlyElementsOf(BASELINE.subList(0, 12));
        var migrated = jdbc.queryForMap("SELECT * FROM content_sources WHERE source_id = 'fictional@1'");
        assertThat(migrated).containsEntry("metadata_recorded", false).containsEntry("attribution_text", null);
        migrated.remove("metadata_recorded");
        migrated.remove("attribution_text");
        assertThat(migrated).isEqualTo(original);
        assertThat(jdbc.queryForMap("SELECT * FROM content_provenance WHERE resource_id = ?", quiz))
                .isEqualTo(provenance);
    }

    @Test
    void upgradeFromV12PreservesExistingDataAndCreatesQuizMediaRegistry() {
        String schema = newSchema();
        Flyway.configure().dataSource(url, user, password).schemas(schema).target("12").load().migrate();
        JdbcTemplate jdbc = jdbcForSchema(schema);
        UUID quiz = UUID.randomUUID();
        UUID question = UUID.randomUUID();
        jdbc.update("INSERT INTO toeic_quizzes (quiz_id, title, part, premium, published) VALUES (?, 'V12 Quiz', 1, false, true)", quiz);
        jdbc.update("""
                INSERT INTO toeic_questions
                    (question_id, quiz_id, position, prompt, option_a, option_b, option_c, option_d,
                     correct_choice, explanation, audio_url, image_url)
                VALUES (?, ?, 1, 'Legacy prompt', 'A', 'B', 'C', 'D', 'A', 'Legacy exp',
                        '/ms/v1/contents/media/legacy-v12.mp3', '/ms/v1/contents/media/legacy-v12.png')
                """, question, quiz);
        var quizzesBefore = jdbc.queryForList("SELECT * FROM toeic_quizzes ORDER BY quiz_id");
        var questionsBefore = jdbc.queryForList("SELECT * FROM toeic_questions ORDER BY question_id");

        Flyway flyway = Flyway.configure().dataSource(url, user, password).schemas(schema).load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(BASELINE.size() - 12);
        flyway.validate();

        assertThat(history(jdbc)).containsExactlyElementsOf(BASELINE);
        assertThat(jdbc.queryForList("SELECT * FROM toeic_quizzes ORDER BY quiz_id")).isEqualTo(quizzesBefore);
        assertThat(jdbc.queryForList("SELECT * FROM toeic_questions ORDER BY question_id")).isEqualTo(questionsBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_media", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_media_links", Long.class)).isZero();
    }

    private static List<BaselineEntry> history(JdbcTemplate jdbc) {
        return jdbc.query("""
                SELECT version, description, checksum, success FROM flyway_schema_history
                WHERE version IS NOT NULL ORDER BY installed_rank
                """, (rs, row) -> {
                    assertThat(rs.getBoolean("success")).isTrue();
                    return new BaselineEntry(rs.getString("version"), rs.getString("description"), rs.getInt("checksum"));
                });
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

        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();

        List<Map<String, Object>> afterHistory = jdbc.queryForList(
                "SELECT version, description, checksum, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");
        assertThat(afterHistory).hasSize(BASELINE.size());
        assertThat(afterHistory.subList(0, 7)).isEqualTo(beforeHistory);
        assertThat(history(jdbc)).containsExactlyElementsOf(BASELINE);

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
        Path v11 = tempMigrations.resolve("V11__import_results_dedupe_release.sql");
        Files.writeString(v11, Files.readString(v11) + "\n-- tampered checksum\n");

        Flyway tampered = Flyway.configure()
                .dataSource(url, user, password)
                .schemas(schema)
                .locations("filesystem:" + tempMigrations)
                .load();

        assertThatThrownBy(tampered::validate).isInstanceOf(FlywayException.class)
                .hasMessageContaining("Migration checksum mismatch for migration version 11");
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
