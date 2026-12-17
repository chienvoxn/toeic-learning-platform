package com.toeic.content.media.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.toeic.content.media.core.LegacyMediaReport;
import com.toeic.content.media.core.LegacyMediaReport.Category;
import com.toeic.content.media.core.LegacyVerificationResult;
import com.toeic.content.media.core.MediaValidators;
import com.toeic.content.media.core.QuizMediaKind;
import com.toeic.content.media.core.QuizMediaRecord;
import com.toeic.content.media.core.QuizMediaStatus;
import com.toeic.content.media.data.JdbcQuizMediaRepository;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class LegacyMediaVerifierDatabaseIT {
    private static final List<String> CREATED_SCHEMAS = new ArrayList<>();
    private static String url;
    private static String user;
    private static String password;

    @BeforeAll
    static void requireDatabase() {
        url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        assertThat(url).as("Use a loopback phase3b_* PostgreSQL test database")
                .matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
        assertThat(user).as("TOEIC_CONTENT_TEST_DB_USER").isNotBlank();
        assertThat(password).as("TOEIC_CONTENT_TEST_DB_PASSWORD").isNotNull();
    }

    @AfterAll
    static void cleanupSchemas() {
        if (url == null || user == null || password == null) {
            return;
        }
        JdbcTemplate root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        for (String schema : CREATED_SCHEMAS) {
            root.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private record SchemaEnv(String schema, DriverManagerDataSource dataSource, JdbcTemplate jdbc,
                             JdbcQuizMediaRepository repository) {}

    private static SchemaEnv newMigratedSchema() {
        String schema = "quiz_media_it_" + UUID.randomUUID().toString().replace("-", "");
        CREATED_SCHEMAS.add(schema);
        Flyway flyway = Flyway.configure().dataSource(url, user, password).schemas(schema).target("13").load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(13);
        flyway.validate();
        DriverManagerDataSource ds = new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password);
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        JdbcQuizMediaRepository repo = new JdbcQuizMediaRepository(jdbc, new DataSourceTransactionManager(ds));
        return new SchemaEnv(schema, ds, jdbc, repo);
    }

    @Test
    void migrationV13CreatesSchemaConstraintsAndPartialUniqueActiveLinkIndex() {
        SchemaEnv env = newMigratedSchema();
        JdbcTemplate jdbc = env.jdbc();

        List<String> tables = jdbc.queryForList("""
                SELECT tablename FROM pg_tables
                WHERE schemaname = ? AND tablename IN ('quiz_media', 'quiz_media_links')
                ORDER BY tablename
                """, String.class, env.schema());
        assertThat(tables).containsExactly("quiz_media", "quiz_media_links");

        String activeSlotIndex = jdbc.queryForObject("""
                SELECT indexdef FROM pg_indexes
                WHERE schemaname = ? AND indexname = 'uq_quiz_media_links_active_slot'
                """, String.class, env.schema());
        assertThat(activeSlotIndex)
                .contains("CREATE UNIQUE INDEX")
                .contains("(quiz_id, question_id, role)")
                .contains("removed_at IS NULL");

        UUID mediaA = UUID.randomUUID();
        UUID mediaB = UUID.randomUUID();
        UUID quizId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();

        // Invalid status rejected by CHECK
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO quiz_media (media_id, file_name, status, legacy)
                VALUES (?, 'bad-status.mp3', 'PUBLIC', true)
                """, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Traversal and path-separator file_name values rejected by CHECK (including backslash)
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO quiz_media (media_id, file_name, status, legacy)
                VALUES (?, '../escape.mp3', 'QUARANTINED', true)
                """, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO quiz_media (media_id, file_name, status, legacy)
                VALUES (?, 'sub/file.mp3', 'QUARANTINED', true)
                """, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO quiz_media (media_id, file_name, status, legacy)
                VALUES (?, 'a\\b.mp3', 'QUARANTINED', true)
                """, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO quiz_media (media_id, file_name, status, legacy)
                VALUES (?, '..\\x.mp3', 'QUARANTINED', true)
                """, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);

        // READY requires kind, verified_mime, sha256, size_bytes, verified_at
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO quiz_media (media_id, file_name, status, legacy)
                VALUES (?, 'incomplete-ready.mp3', 'READY', true)
                """, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Valid READY rows + active link uniqueness + soft-delete re-link
        jdbc.update("""
                INSERT INTO quiz_media (media_id, file_name, uploader_user_id, kind, declared_mime,
                    verified_mime, sha256, size_bytes, status, legacy, verified_at)
                VALUES (?, 'valid-a.mp3', NULL, 'AUDIO', 'audio/mpeg', 'audio/mpeg', ?, 1024, 'READY', true, now())
                """, mediaA, "a".repeat(64));
        jdbc.update("""
                INSERT INTO quiz_media (media_id, file_name, uploader_user_id, kind, declared_mime,
                    verified_mime, sha256, size_bytes, status, legacy, verified_at)
                VALUES (?, 'valid-b.mp3', NULL, 'AUDIO', 'audio/mpeg', 'audio/mpeg', ?, 1024, 'READY', true, now())
                """, mediaB, "b".repeat(64));

        // Duplicate file_name rejected
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO quiz_media (media_id, file_name, status, legacy)
                VALUES (?, 'valid-a.mp3', 'QUARANTINED', true)
                """, UUID.randomUUID()))
                .isInstanceOf(DuplicateKeyException.class);

        UUID link1 = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO quiz_media_links (link_id, media_id, quiz_id, question_id, role, removed_at)
                VALUES (?, ?, ?, ?, 'AUDIO', NULL)
                """, link1, mediaA, quizId, questionId);

        // Second active link for same (quiz_id, question_id, role) rejected
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO quiz_media_links (link_id, media_id, quiz_id, question_id, role, removed_at)
                VALUES (?, ?, ?, ?, 'AUDIO', NULL)
                """, UUID.randomUUID(), mediaB, quizId, questionId))
                .isInstanceOf(DuplicateKeyException.class);

        // Soft-deleting link1 allows creating a new active link for the same slot
        jdbc.update("UPDATE quiz_media_links SET removed_at = now() WHERE link_id = ?", link1);
        assertThat(jdbc.update("""
                INSERT INTO quiz_media_links (link_id, media_id, quiz_id, question_id, role, removed_at)
                VALUES (?, ?, ?, ?, 'AUDIO', NULL)
                """, UUID.randomUUID(), mediaB, quizId, questionId)).isEqualTo(1);
    }

    @Test
    void upgradeFromV12ToV13PreservesExistingQuizAndQuestionData() {
        String schema = "quiz_media_v12_up_" + UUID.randomUUID().toString().replace("-", "");
        CREATED_SCHEMAS.add(schema);
        Flyway.configure().dataSource(url, user, password).schemas(schema).target("12").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password));

        UUID quizId = UUID.randomUUID();
        UUID q1 = UUID.randomUUID();
        insertQuiz(jdbc, quizId, "V12 Legacy Quiz", 1, false, true);
        insertQuestion(jdbc, q1, quizId, 1, "/ms/v1/contents/media/v12-audio.mp3", "/ms/v1/contents/media/v12-img.png");

        var quizzesBefore = jdbc.queryForList("SELECT * FROM toeic_quizzes ORDER BY quiz_id");
        var questionsBefore = jdbc.queryForList("SELECT * FROM toeic_questions ORDER BY question_id");

        Flyway v13 = Flyway.configure().dataSource(url, user, password).schemas(schema).target("13").load();
        assertThat(v13.migrate().migrationsExecuted).isEqualTo(1);
        v13.validate();

        assertThat(jdbc.queryForList("SELECT * FROM toeic_quizzes ORDER BY quiz_id")).isEqualTo(quizzesBefore);
        assertThat(jdbc.queryForList("SELECT * FROM toeic_questions ORDER BY question_id")).isEqualTo(questionsBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_media", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM quiz_media_links", Long.class)).isZero();
    }

    @Test
    void m0DryRunReportClassifiesFullLegacyMatrixWithoutMutatingDatabaseOrDisk(@TempDir Path tempRoot) throws Exception {
        SchemaEnv env = newMigratedSchema();
        Path mediaDir = Files.createDirectories(tempRoot.resolve("media"));
        Path outsideFile = tempRoot.resolve("outside-secret.mp3");
        Files.write(outsideFile, validMp3(16));

        byte[] mp3Bytes = validMp3(16);
        byte[] pngBytes = validPng();
        Files.write(mediaDir.resolve("shared-audio.mp3"), mp3Bytes);
        Files.write(mediaDir.resolve("valid-img.png"), pngBytes);
        Files.write(mediaDir.resolve("spoofed.mp3"), pngBytes); // PNG bytes renamed to .mp3
        Files.write(mediaDir.resolve("corrupted.wav"), "RIFFxxxxWAVEcorrupt".getBytes(StandardCharsets.UTF_8));
        Files.write(mediaDir.resolve("orphan.mp3"), mp3Bytes);
        Files.write(mediaDir.resolve("unknown.bin"), "random-binary".getBytes(StandardCharsets.UTF_8));

        UUID quiz1 = UUID.randomUUID();
        UUID quiz2 = UUID.randomUUID();
        insertQuiz(env.jdbc(), quiz1, "Quiz 1", 1, false, true);
        insertQuiz(env.jdbc(), quiz2, "Quiz 2", 3, true, true);

        insertQuestion(env.jdbc(), UUID.randomUUID(), quiz1, 1,
                "/ms/v1/contents/media/shared-audio.mp3", "/ms/v1/contents/media/valid-img.png");
        insertQuestion(env.jdbc(), UUID.randomUUID(), quiz2, 1,
                "/ms/v1/contents/media/shared-audio.mp3", "https://external.example.test/pic.jpg");
        insertQuestion(env.jdbc(), UUID.randomUUID(), quiz1, 2,
                "/ms/v1/contents/media/missing.mp3", "/ms/v1/contents/media/spoofed.mp3");
        insertQuestion(env.jdbc(), UUID.randomUUID(), quiz1, 3,
                "/ms/v1/contents/media/corrupted.wav", "/ms/v1/contents/media/../outside-secret.mp3");
        insertQuestion(env.jdbc(), UUID.randomUUID(), quiz2, 2,
                "/etc/passwd", "C:\\Windows\\win.ini");

        Map<String, String> diskBefore = snapshotDir(mediaDir);
        var questionsBefore = env.jdbc().queryForList(
                "SELECT question_id, audio_url, image_url FROM toeic_questions ORDER BY question_id");

        LegacyMediaReportService reportService = new LegacyMediaReportService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults());
        LegacyMediaReport report = reportService.generateReport();

        assertThat(report.referencedValidCount()).isEqualTo(2); // shared-audio.mp3, valid-img.png
        assertThat(report.referencedMissingOnDiskCount()).isEqualTo(1); // missing.mp3
        assertThat(report.referencedInvalidStructureCount()).isEqualTo(2); // spoofed.mp3, corrupted.wav
        assertThat(report.unreferencedOnDiskCount()).isEqualTo(2); // orphan.mp3, unknown.bin
        assertThat(report.externalUrlCount()).isEqualTo(1);
        assertThat(report.unsafeReferenceCount()).isEqualTo(3); // ../outside-secret.mp3, /etc/passwd, C:\Windows\win.ini

        // Ensure shared-audio.mp3 records referenceCount == 2
        assertThat(report.items())
                .anySatisfy(item -> {
                    assertThat(item.category()).isEqualTo(Category.REFERENCED_VALID);
                    assertThat(item.fileName()).isEqualTo("shared-audio.mp3");
                    assertThat(item.referenceCount()).isEqualTo(2);
                });

        // External URL & unsafe paths must NOT leak raw URLs/host paths in item.fileName
        assertThat(report.items())
                .filteredOn(i -> i.category() == Category.EXTERNAL_URL || i.category() == Category.UNSAFE_REFERENCE)
                .allSatisfy(i -> assertThat(i.fileName()).isNull());

        // Strictly dry-run: zero DB mutations, zero disk mutations
        assertThat(env.jdbc().queryForObject("SELECT count(*) FROM quiz_media", Long.class)).isZero();
        assertThat(env.jdbc().queryForObject("SELECT count(*) FROM quiz_media_links", Long.class)).isZero();
        assertThat(env.jdbc().queryForList(
                "SELECT question_id, audio_url, image_url FROM toeic_questions ORDER BY question_id"))
                .isEqualTo(questionsBefore);
        assertThat(snapshotDir(mediaDir)).isEqualTo(diskBefore);
        assertThat(Files.exists(outsideFile)).isTrue();
    }

    @Test
    void m1VerifierProcessesFullMatrixIdempotentlyWithoutDeletingFilesOrMutatingQuestions(@TempDir Path tempRoot)
            throws Exception {
        SchemaEnv env = newMigratedSchema();
        Path mediaDir = Files.createDirectories(tempRoot.resolve("media"));
        Path outsideFile = tempRoot.resolve("outside.mp3");
        Files.write(outsideFile, validMp3(16));

        byte[] mp3Bytes = validMp3(16);
        byte[] wavBytes = validWav(1600);
        byte[] jpgBytes = validJpeg();
        byte[] pngBytes = validPng();
        byte[] webpBytes = validWebp();

        Files.write(mediaDir.resolve("shared.mp3"), mp3Bytes);
        Files.write(mediaDir.resolve("single.wav"), wavBytes);
        Files.write(mediaDir.resolve("photo.jpg"), jpgBytes);
        Files.write(mediaDir.resolve("diagram.png"), pngBytes);
        Files.write(mediaDir.resolve("scene.webp"), webpBytes);
        Files.write(mediaDir.resolve("fake-audio.mp3"), pngBytes); // spoofed extension
        Files.write(mediaDir.resolve("broken-audio.mp3"), "not-an-mp3-frame".getBytes(StandardCharsets.UTF_8));
        Files.write(mediaDir.resolve("conflict.mp3"), mp3Bytes); // referenced in BOTH audio_url and image_url
        Files.write(mediaDir.resolve("wrong-role.png"), pngBytes); // PNG referenced in audio_url
        Files.write(mediaDir.resolve("unreferenced.mp3"), mp3Bytes);
        Files.write(mediaDir.resolve("unreferenced.bin"), "opaque".getBytes(StandardCharsets.UTF_8));

        UUID quiz1 = UUID.randomUUID();
        UUID quiz2 = UUID.randomUUID();
        insertQuiz(env.jdbc(), quiz1, "Quiz Alpha", 1, false, true);
        insertQuiz(env.jdbc(), quiz2, "Quiz Beta", 3, true, true);

        UUID q1 = UUID.randomUUID();
        UUID q2 = UUID.randomUUID();
        UUID q3 = UUID.randomUUID();
        UUID q4 = UUID.randomUUID();
        UUID q5 = UUID.randomUUID();
        UUID q6 = UUID.randomUUID();
        UUID q7 = UUID.randomUUID();

        insertQuestion(env.jdbc(), q1, quiz1, 1, "/ms/v1/contents/media/shared.mp3", "/ms/v1/contents/media/photo.jpg");
        insertQuestion(env.jdbc(), q2, quiz2, 1, "/ms/v1/contents/media/shared.mp3", "/ms/v1/contents/media/diagram.png");
        insertQuestion(env.jdbc(), q3, quiz1, 2, "/ms/v1/contents/media/single.wav", "/ms/v1/contents/media/scene.webp");
        insertQuestion(env.jdbc(), q4, quiz1, 3, "/ms/v1/contents/media/missing.mp3", "https://cdn.example.test/ext.png");
        insertQuestion(env.jdbc(), q5, quiz1, 4, "/ms/v1/contents/media/fake-audio.mp3", "/ms/v1/contents/media/conflict.mp3");
        insertQuestion(env.jdbc(), q6, quiz2, 2, "/ms/v1/contents/media/conflict.mp3", "/ms/v1/contents/media/../outside.mp3");
        insertQuestion(env.jdbc(), q7, quiz2, 3, "/ms/v1/contents/media/wrong-role.png", "/etc/passwd");
        insertQuestion(env.jdbc(), UUID.randomUUID(), quiz2, 4, "/ms/v1/contents/media/broken-audio.mp3", "file:///etc/hosts");

        Map<String, String> diskBefore = snapshotDir(mediaDir);
        var questionsBefore = env.jdbc().queryForList(
                "SELECT question_id, audio_url, image_url FROM toeic_questions ORDER BY question_id");

        LegacyMediaVerifierService verifier = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 200, Duration.ofSeconds(30), Clock.systemUTC());

        LegacyVerificationResult run1 = verifier.verify();
        assertThat(run1.skippedBecauseLocked()).isFalse();
        assertThat(run1.hasMore()).isFalse();
        assertThat(run1.markedReadyCount()).isEqualTo(5); // shared.mp3, single.wav, photo.jpg, diagram.png, scene.webp
        assertThat(run1.linksCreatedCount()).isEqualTo(6); // shared.mp3 x2 + 4 single links
        assertThat(run1.markedQuarantinedCount()).isEqualTo(7); // missing, fake-audio, broken-audio, conflict, wrong-role, unreferenced.mp3, unreferenced.bin
        assertThat(run1.externalUrlCount()).isEqualTo(1);
        assertThat(run1.unsafeReferenceCount()).isEqualTo(3);

        Map<String, QuizMediaRecord> mediaByName = env.repository().findAllQuizMediaByFileName();
        assertThat(mediaByName).hasSize(12);
        assertThat(mediaByName).doesNotContainKeys("outside.mp3", "../outside.mp3", "ext.png", "/etc/passwd");

        // Every legacy row has legacy=true and uploader_user_id=NULL (NEVER fabricated owner)
        assertThat(mediaByName.values()).allSatisfy(rec -> {
            assertThat(rec.legacy()).isTrue();
            assertThat(rec.uploaderUserId()).isNull();
        });

        // Verify READY records & exact sha256/size/verified_mime
        QuizMediaRecord shared = mediaByName.get("shared.mp3");
        assertThat(shared.status()).isEqualTo(QuizMediaStatus.READY);
        assertThat(shared.kind()).isEqualTo(QuizMediaKind.AUDIO);
        assertThat(shared.verifiedMime()).isEqualTo("audio/mpeg");
        assertThat(shared.sizeBytes()).isEqualTo((long) mp3Bytes.length);
        assertThat(shared.sha256()).isEqualTo(sha256Hex(mp3Bytes));
        assertThat(shared.verifiedAt()).isNotNull();

        // Shared file has 2 active links across 2 quizzes/questions
        var sharedLinks = env.repository().findActiveLinksByMediaId(shared.mediaId());
        assertThat(sharedLinks).hasSize(2);
        assertThat(sharedLinks).extracting(l -> l.quizId() + ":" + l.questionId() + ":" + l.role())
                .containsExactlyInAnyOrder(
                        quiz1 + ":" + q1 + ":AUDIO",
                        quiz2 + ":" + q2 + ":AUDIO");

        assertThat(mediaByName.get("single.wav").verifiedMime()).isEqualTo("audio/wav");
        assertThat(mediaByName.get("photo.jpg").verifiedMime()).isEqualTo("image/jpeg");
        assertThat(mediaByName.get("diagram.png").verifiedMime()).isEqualTo("image/png");
        assertThat(mediaByName.get("scene.webp").verifiedMime()).isEqualTo("image/webp");

        // Verify QUARANTINED records have NO active links and verified_mime=NULL
        for (String quarantinedName : List.of("missing.mp3", "fake-audio.mp3", "broken-audio.mp3",
                "conflict.mp3", "wrong-role.png", "unreferenced.mp3", "unreferenced.bin")) {
            QuizMediaRecord rec = mediaByName.get(quarantinedName);
            assertThat(rec).as("quarantined row for %s", quarantinedName).isNotNull();
            assertThat(rec.status()).isEqualTo(QuizMediaStatus.QUARANTINED);
            assertThat(rec.verifiedMime()).isNull();
            assertThat(rec.verifiedAt()).isNull();
            assertThat(env.repository().findActiveLinksByMediaId(rec.mediaId())).isEmpty();
        }
        assertThat(mediaByName.get("unreferenced.bin").kind()).isNull();
        assertThat(mediaByName.get("conflict.mp3").kind()).isNull();

        // Non-destructive guarantees: files on disk & toeic_questions rows completely untouched
        assertThat(snapshotDir(mediaDir)).isEqualTo(diskBefore);
        assertThat(Files.exists(outsideFile)).isTrue();
        assertThat(env.jdbc().queryForList(
                "SELECT question_id, audio_url, image_url FROM toeic_questions ORDER BY question_id"))
                .isEqualTo(questionsBefore);

        // Idempotency: run 2 & run 3 produce zero new rows/links, quarantined files stay quarantined
        var mediaRowsAfterRun1 = env.jdbc().queryForList(
                "SELECT media_id, file_name, uploader_user_id, kind, verified_mime, sha256, size_bytes, status, legacy FROM quiz_media ORDER BY file_name");
        var linkRowsAfterRun1 = env.jdbc().queryForList(
                "SELECT link_id, media_id, quiz_id, question_id, role, removed_at FROM quiz_media_links ORDER BY link_id");

        LegacyVerificationResult run2 = verifier.verify();
        LegacyVerificationResult run3 = verifier.verify();
        assertThat(run2.linksCreatedCount()).isZero();
        assertThat(run2.promotedFromQuarantinedCount()).isZero();
        assertThat(run3.linksCreatedCount()).isZero();
        assertThat(run3.promotedFromQuarantinedCount()).isZero();

        assertThat(env.jdbc().queryForList(
                "SELECT media_id, file_name, uploader_user_id, kind, verified_mime, sha256, size_bytes, status, legacy FROM quiz_media ORDER BY file_name"))
                .isEqualTo(mediaRowsAfterRun1);
        assertThat(env.jdbc().queryForList(
                "SELECT link_id, media_id, quiz_id, question_id, role, removed_at FROM quiz_media_links ORDER BY link_id"))
                .isEqualTo(linkRowsAfterRun1);
    }

    @Test
    void quarantinedLegacyFilePromotesToReadyOnlyWhenRepairedAndRecordedInReport(@TempDir Path mediaDir) throws Exception {
        SchemaEnv env = newMigratedSchema();
        Path file = mediaDir.resolve("repairable.mp3");
        Files.write(file, "corrupted-initial".getBytes(StandardCharsets.UTF_8));

        UUID quizId = UUID.randomUUID();
        UUID qId = UUID.randomUUID();
        insertQuiz(env.jdbc(), quizId, "Repair Quiz", 2, false, true);
        insertQuestion(env.jdbc(), qId, quizId, 1, "/ms/v1/contents/media/repairable.mp3", null);

        LegacyMediaVerifierService verifier = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());

        LegacyVerificationResult run1 = verifier.verify();
        assertThat(run1.markedQuarantinedCount()).isEqualTo(1);
        QuizMediaRecord quarantined = env.repository().findAllQuizMediaByFileName().get("repairable.mp3");
        assertThat(quarantined.status()).isEqualTo(QuizMediaStatus.QUARANTINED);
        assertThat(env.repository().findActiveLinksByMediaId(quarantined.mediaId())).isEmpty();

        // Still corrupted -> stays QUARANTINED
        LegacyVerificationResult run2 = verifier.verify();
        assertThat(run2.promotedFromQuarantinedCount()).isZero();
        assertThat(env.repository().findAllQuizMediaByFileName().get("repairable.mp3").status())
                .isEqualTo(QuizMediaStatus.QUARANTINED);

        // Operator repairs the file on disk with valid MP3 bytes
        byte[] repairedBytes = validMp3(16);
        Files.write(file, repairedBytes);

        LegacyVerificationResult run3 = verifier.verify();
        assertThat(run3.promotedFromQuarantinedCount()).isEqualTo(1);
        assertThat(run3.linksCreatedCount()).isEqualTo(1);
        assertThat(run3.transitions()).anySatisfy(t -> {
            assertThat(t.fileName()).isEqualTo("repairable.mp3");
            assertThat(t.fromStatus()).isEqualTo(QuizMediaStatus.QUARANTINED);
            assertThat(t.toStatus()).isEqualTo(QuizMediaStatus.READY);
        });

        QuizMediaRecord promoted = env.repository().findAllQuizMediaByFileName().get("repairable.mp3");
        assertThat(promoted.mediaId()).isEqualTo(quarantined.mediaId());
        assertThat(promoted.status()).isEqualTo(QuizMediaStatus.READY);
        assertThat(promoted.uploaderUserId()).isNull();
        assertThat(promoted.legacy()).isTrue();
        assertThat(promoted.verifiedMime()).isEqualTo("audio/mpeg");
        assertThat(promoted.sha256()).isEqualTo(sha256Hex(repairedBytes));
        assertThat(env.repository().findActiveLinksByMediaId(promoted.mediaId())).hasSize(1);
    }

    @Test
    void nonLegacyManagedRowsAreNeverOverwrittenOrQuarantinedByVerifier(@TempDir Path mediaDir) throws Exception {
        SchemaEnv env = newMigratedSchema();
        byte[] mp3Bytes = validMp3(16);
        Files.write(mediaDir.resolve("new-upload.mp3"), mp3Bytes);

        UUID uploader = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        env.jdbc().update("""
                INSERT INTO quiz_media (media_id, file_name, uploader_user_id, kind, declared_mime,
                    verified_mime, sha256, size_bytes, status, legacy, verified_at)
                VALUES (?, 'new-upload.mp3', ?, 'AUDIO', 'audio/mpeg', 'audio/mpeg', ?, ?, 'UNLINKED', false, now())
                """, mediaId, uploader, sha256Hex(mp3Bytes), mp3Bytes.length);

        LegacyMediaVerifierService verifier = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult result = verifier.verify();

        assertThat(result.skippedNonLegacyCount()).isEqualTo(1);
        assertThat(result.markedQuarantinedCount()).isZero();
        QuizMediaRecord stored = env.repository().findAllQuizMediaByFileName().get("new-upload.mp3");
        assertThat(stored.mediaId()).isEqualTo(mediaId);
        assertThat(stored.uploaderUserId()).isEqualTo(uploader);
        assertThat(stored.status()).isEqualTo(QuizMediaStatus.UNLINKED);
        assertThat(stored.legacy()).isFalse();
    }

    @Test
    void boundedBatchResumesCleanlyAcrossRestarts(@TempDir Path mediaDir) throws Exception {
        SchemaEnv env = newMigratedSchema();
        byte[] mp3Bytes = validMp3(16);
        UUID quizId = UUID.randomUUID();
        insertQuiz(env.jdbc(), quizId, "Batch Quiz", 1, false, true);

        for (int i = 1; i <= 5; i++) {
            String name = String.format("batch-%02d.mp3", i);
            Files.write(mediaDir.resolve(name), mp3Bytes);
            insertQuestion(env.jdbc(), UUID.randomUUID(), quizId, i, "/ms/v1/contents/media/" + name, null);
        }

        // Batch size = 2: Run 1 processes 2, Run 2 (new instance simulating restart) processes 2, Run 3 processes 1
        LegacyMediaVerifierService pass1 = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 2, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult r1 = pass1.verify();
        assertThat(r1.processedCount()).isEqualTo(2);
        assertThat(r1.markedReadyCount()).isEqualTo(2);
        assertThat(r1.hasMore()).isTrue();
        assertThat(r1.pendingRemainingCount()).isEqualTo(3);

        LegacyMediaVerifierService pass2AfterRestart = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 2, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult r2 = pass2AfterRestart.verify();
        assertThat(r2.processedCount()).isEqualTo(2);
        assertThat(r2.markedReadyCount()).isEqualTo(2);
        assertThat(r2.hasMore()).isTrue();
        assertThat(r2.pendingRemainingCount()).isEqualTo(1);

        LegacyMediaVerifierService pass3AfterRestart = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 2, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult r3 = pass3AfterRestart.verify();
        assertThat(r3.processedCount()).isEqualTo(1);
        assertThat(r3.markedReadyCount()).isEqualTo(1);
        assertThat(r3.hasMore()).isFalse();
        assertThat(r3.pendingRemainingCount()).isZero();

        assertThat(env.repository().findAllQuizMediaByFileName()).hasSize(5);
        assertThat(env.repository().findAllQuizMediaByFileName().values())
                .allSatisfy(m -> assertThat(m.status()).isEqualTo(QuizMediaStatus.READY));
    }

    @Test
    void multiReplicaLockPreventsConcurrentOverlapAndProceedsAfterRelease(@TempDir Path mediaDir) throws Exception {
        SchemaEnv env = newMigratedSchema();
        Files.write(mediaDir.resolve("locked.mp3"), validMp3(16));
        UUID quizId = UUID.randomUUID();
        insertQuiz(env.jdbc(), quizId, "Lock Quiz", 1, false, true);
        insertQuestion(env.jdbc(), UUID.randomUUID(), quizId, 1, "/ms/v1/contents/media/locked.mp3", null);

        LegacyMediaVerifierService replicaB = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());

        // Hold advisory lock on another connection (simulating Replica A)
        try (Connection replicaAConn = env.dataSource().getConnection();
             PreparedStatement lockStmt = replicaAConn.prepareStatement(
                     "SELECT pg_try_advisory_lock(?, hashtext(COALESCE(current_schema(), 'public')))")) {
            lockStmt.setInt(1, JdbcQuizMediaRepository.ADVISORY_LOCK_NAMESPACE);
            try (ResultSet rs = lockStmt.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean(1)).isTrue();
            }

            LegacyVerificationResult skipped = replicaB.verify();
            assertThat(skipped.skippedBecauseLocked()).isTrue();
            assertThat(skipped.processedCount()).isZero();
            assertThat(env.repository().findAllQuizMediaByFileName()).isEmpty();

            try (PreparedStatement unlockStmt = replicaAConn.prepareStatement(
                    "SELECT pg_advisory_unlock(?, hashtext(COALESCE(current_schema(), 'public')))")) {
                unlockStmt.setInt(1, JdbcQuizMediaRepository.ADVISORY_LOCK_NAMESPACE);
                unlockStmt.executeQuery().close();
            }
        }

        // After lock release, Replica B completes normally
        LegacyVerificationResult completed = replicaB.verify();
        assertThat(completed.skippedBecauseLocked()).isFalse();
        assertThat(completed.markedReadyCount()).isEqualTo(1);
        assertThat(env.repository().findAllQuizMediaByFileName().get("locked.mp3").status())
                .isEqualTo(QuizMediaStatus.READY);
    }

    @Test
    void unsafeDiskEntriesAreSkippedSafelyWithoutReading(@TempDir Path tempRoot) throws Exception {
        SchemaEnv env = newMigratedSchema();
        Path mediaDir = Files.createDirectories(tempRoot.resolve("media"));
        Path nestedDir = Files.createDirectories(mediaDir.resolve("nested"));
        Files.write(nestedDir.resolve("inside-nested.mp3"), validMp3(16));
        Files.write(mediaDir.resolve("normal-orphan.mp3"), validMp3(16));

        LegacyMediaReportService reportService = new LegacyMediaReportService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults());
        LegacyMediaReport report = reportService.generateReport();
        assertThat(report.unsafeDiskEntryCount()).isEqualTo(1);
        assertThat(report.unreferencedOnDiskCount()).isEqualTo(1);

        LegacyMediaVerifierService verifier = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult result = verifier.verify();
        assertThat(result.unsafeDiskEntryCount()).isEqualTo(1);
        assertThat(result.markedQuarantinedCount()).isEqualTo(1);
        assertThat(env.repository().findAllQuizMediaByFileName().keySet()).containsExactly("normal-orphan.mp3");
        assertThat(Files.exists(nestedDir.resolve("inside-nested.mp3"))).isTrue();
    }

    @Test
    void timeBudgetStopsCleanlyAndResumesOnNextPass(@TempDir Path mediaDir) throws Exception {
        SchemaEnv env = newMigratedSchema();
        byte[] mp3Bytes = validMp3(16);
        UUID quizId = UUID.randomUUID();
        insertQuiz(env.jdbc(), quizId, "Duration Quiz", 1, false, true);
        for (int i = 1; i <= 3; i++) {
            String name = String.format("timed-%02d.mp3", i);
            Files.write(mediaDir.resolve(name), mp3Bytes);
            insertQuestion(env.jdbc(), UUID.randomUUID(), quizId, i, "/ms/v1/contents/media/" + name, null);
        }

        // Custom clock that advances 2 seconds per instant() call so a 1-second budget stops after 1 item
        java.util.concurrent.atomic.AtomicLong epochSeconds = new java.util.concurrent.atomic.AtomicLong(1_700_000_000L);
        Clock tickingClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return java.time.ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public java.time.Instant instant() {
                return java.time.Instant.ofEpochSecond(epochSeconds.addAndGet(2));
            }
        };

        LegacyMediaVerifierService shortBudget = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(1), tickingClock);
        LegacyVerificationResult r1 = shortBudget.verify();
        assertThat(r1.processedCount()).isEqualTo(1);
        assertThat(r1.hasMore()).isTrue();
        assertThat(r1.pendingRemainingCount()).isEqualTo(2);

        LegacyMediaVerifierService normalBudget = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult r2 = normalBudget.verify();
        assertThat(r2.processedCount()).isEqualTo(2);
        assertThat(r2.hasMore()).isFalse();
        assertThat(r2.pendingRemainingCount()).isZero();
        assertThat(env.repository().findAllQuizMediaByFileName()).hasSize(3);
    }

    @Test
    void readyLegacyMediaWithoutActiveQuestionReferencesRemainsReadyForSnapshots(@TempDir Path mediaDir) throws Exception {
        SchemaEnv env = newMigratedSchema();
        byte[] mp3Bytes = validMp3(16);
        Files.write(mediaDir.resolve("snapshot-held.mp3"), mp3Bytes);
        UUID quizId = UUID.randomUUID();
        UUID qId = UUID.randomUUID();
        insertQuiz(env.jdbc(), quizId, "Snapshot Quiz", 1, false, true);
        insertQuestion(env.jdbc(), qId, quizId, 1, "/ms/v1/contents/media/snapshot-held.mp3", null);

        LegacyMediaVerifierService verifier = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());
        assertThat(verifier.verify().markedReadyCount()).isEqualTo(1);

        // Simulate quiz question deleted later (attempt snapshot may still reference snapshot-held.mp3)
        env.jdbc().update("DELETE FROM toeic_questions WHERE question_id = ?", qId);

        LegacyVerificationResult rerun = verifier.verify();
        assertThat(rerun.markedQuarantinedCount()).isZero();
        QuizMediaRecord stored = env.repository().findAllQuizMediaByFileName().get("snapshot-held.mp3");
        assertThat(stored.status()).isEqualTo(QuizMediaStatus.READY);
        assertThat(env.repository().findActiveLinksByMediaId(stored.mediaId())).isEmpty();
        Integer retiredCount = env.jdbc().queryForObject(
                "SELECT count(*) FROM quiz_media_links WHERE media_id = ? AND removed_at IS NOT NULL",
                Integer.class, stored.mediaId());
        assertThat(retiredCount).isEqualTo(1);
        assertThat(Files.exists(mediaDir.resolve("snapshot-held.mp3"))).isTrue();
    }

    @Test
    void changedQuestionUrlRetiresStaleLinkAndAssignsNewMediaIdempotently(@TempDir Path mediaDir) throws Exception {
        SchemaEnv env = newMigratedSchema();
        byte[] audioA = validMp3(16);
        byte[] audioB = validMp3(17);
        byte[] audioC = validMp3(18);
        Files.write(mediaDir.resolve("a.mp3"), audioA);
        Files.write(mediaDir.resolve("c.mp3"), audioC);

        UUID quiz1 = UUID.randomUUID();
        UUID quiz2 = UUID.randomUUID();
        insertQuiz(env.jdbc(), quiz1, "Quiz One", 1, false, true);
        insertQuiz(env.jdbc(), quiz2, "Quiz Two", 2, true, true);

        UUID q1 = UUID.randomUUID();
        UUID q2 = UUID.randomUUID();
        UUID q3 = UUID.randomUUID();
        insertQuestion(env.jdbc(), q1, quiz1, 1, "/ms/v1/contents/media/a.mp3", null);
        insertQuestion(env.jdbc(), q2, quiz1, 2, "/ms/v1/contents/media/a.mp3", null);
        insertQuestion(env.jdbc(), q3, quiz2, 1, "/ms/v1/contents/media/c.mp3", null);

        LegacyMediaVerifierService verifier1 = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult run1 = verifier1.verify();
        assertThat(run1.markedReadyCount()).isEqualTo(2); // a.mp3, c.mp3
        assertThat(run1.linksCreatedCount()).isEqualTo(3);
        assertThat(run1.markedQuarantinedCount()).isZero();

        // Author adds new b.mp3 and changes Q1 audio_url from a.mp3 -> b.mp3
        Files.write(mediaDir.resolve("b.mp3"), audioB);
        env.jdbc().update("UPDATE toeic_questions SET audio_url = '/ms/v1/contents/media/b.mp3' WHERE question_id = ?", q1);

        // Simulate restart with a new verifier instance
        LegacyMediaVerifierService verifier2 = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult run2 = verifier2.verify();
        assertThat(run2.markedReadyCount()).isEqualTo(1); // b.mp3
        assertThat(run2.linksCreatedCount()).isEqualTo(1);
        assertThat(run2.processedCount()).isEqualTo(1); // b.mp3 retires a.mp3's Q1 slot atomically; a.mp3 needs no extra pass!

        Map<String, QuizMediaRecord> mediaByName = env.repository().findAllQuizMediaByFileName();
        QuizMediaRecord mediaA = mediaByName.get("a.mp3");
        QuizMediaRecord mediaB = mediaByName.get("b.mp3");
        QuizMediaRecord mediaC = mediaByName.get("c.mp3");

        assertThat(mediaA.status()).isEqualTo(QuizMediaStatus.READY);
        assertThat(mediaB.status()).isEqualTo(QuizMediaStatus.READY);
        assertThat(mediaC.status()).isEqualTo(QuizMediaStatus.READY);

        // b.mp3 now holds the active link for Q1
        var linksB = env.repository().findActiveLinksByMediaId(mediaB.mediaId());
        assertThat(linksB).hasSize(1);
        assertThat(linksB.get(0).questionId()).isEqualTo(q1);

        // a.mp3's Q1 link is soft-deleted (removed_at IS NOT NULL), while its Q2 link remains active
        var linksA = env.repository().findActiveLinksByMediaId(mediaA.mediaId());
        assertThat(linksA).hasSize(1);
        assertThat(linksA.get(0).questionId()).isEqualTo(q2);
        Integer retiredAForQ1 = env.jdbc().queryForObject("""
                SELECT count(*) FROM quiz_media_links
                WHERE media_id = ? AND quiz_id = ? AND question_id = ? AND role = 'AUDIO' AND removed_at IS NOT NULL
                """, Integer.class, mediaA.mediaId(), quiz1, q1);
        assertThat(retiredAForQ1).isEqualTo(1);

        // c.mp3's link on Q3 is untouched
        var linksC = env.repository().findActiveLinksByMediaId(mediaC.mediaId());
        assertThat(linksC).hasSize(1);
        assertThat(linksC.get(0).questionId()).isEqualTo(q3);

        // Files on disk are untouched
        assertThat(Files.exists(mediaDir.resolve("a.mp3"))).isTrue();
        assertThat(Files.exists(mediaDir.resolve("b.mp3"))).isTrue();
        assertThat(Files.exists(mediaDir.resolve("c.mp3"))).isTrue();

        // Run 3 and Run 4 must be completely idempotent: processedCount=0 (no re-hash/re-upsert), linksCreated=0
        var mediaRowsAfterRun2 = env.jdbc().queryForList(
                "SELECT media_id, file_name, status, verified_mime, sha256, size_bytes, legacy FROM quiz_media ORDER BY file_name");
        var linkRowsAfterRun2 = env.jdbc().queryForList(
                "SELECT link_id, media_id, quiz_id, question_id, role, (removed_at IS NOT NULL) AS retired FROM quiz_media_links ORDER BY link_id");

        LegacyVerificationResult run3 = verifier2.verify();
        LegacyVerificationResult run4 = verifier2.verify();
        assertThat(run3.processedCount()).isZero();
        assertThat(run3.linksCreatedCount()).isZero();
        assertThat(run3.markedReadyCount()).isZero();
        assertThat(run4.processedCount()).isZero();
        assertThat(run4.linksCreatedCount()).isZero();

        assertThat(env.jdbc().queryForList(
                "SELECT media_id, file_name, status, verified_mime, sha256, size_bytes, legacy FROM quiz_media ORDER BY file_name"))
                .isEqualTo(mediaRowsAfterRun2);
        assertThat(env.jdbc().queryForList(
                "SELECT link_id, media_id, quiz_id, question_id, role, (removed_at IS NOT NULL) AS retired FROM quiz_media_links ORDER BY link_id"))
                .isEqualTo(linkRowsAfterRun2);

        // Clearing Q2's audio_url retires a.mp3's remaining link while keeping a.mp3 READY and other links untouched
        env.jdbc().update("UPDATE toeic_questions SET audio_url = NULL WHERE question_id = ?", q2);
        LegacyVerificationResult run5 = verifier2.verify();
        assertThat(run5.markedQuarantinedCount()).isZero();
        assertThat(env.repository().findAllQuizMediaByFileName().get("a.mp3").status()).isEqualTo(QuizMediaStatus.READY);
        assertThat(env.repository().findActiveLinksByMediaId(mediaA.mediaId())).isEmpty();
        assertThat(env.repository().findActiveLinksByMediaId(mediaB.mediaId())).hasSize(1);
        assertThat(env.repository().findActiveLinksByMediaId(mediaC.mediaId())).hasSize(1);

        LegacyVerificationResult run6 = verifier2.verify();
        assertThat(run6.processedCount()).isZero();
        assertThat(run6.linksCreatedCount()).isZero();
    }

    @Test
    void mismatchedRoleReferenceDoesNotDemoteReadyLegacyMediaOrCreateInvalidLink(@TempDir Path mediaDir)
            throws Exception {
        SchemaEnv env = newMigratedSchema();
        Files.write(mediaDir.resolve("a.mp3"), validMp3(16));

        UUID quizId = UUID.randomUUID();
        insertQuiz(env.jdbc(), quizId, "Role Mismatch Quiz", 1, false, true);
        UUID q1 = UUID.randomUUID();
        UUID q2 = UUID.randomUUID();
        UUID q3 = UUID.randomUUID();
        insertQuestion(env.jdbc(), q1, quizId, 1, "/ms/v1/contents/media/a.mp3", null);

        LegacyMediaVerifierService verifier1 = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult run1 = verifier1.verify();
        assertThat(run1.markedReadyCount()).isEqualTo(1);
        assertThat(run1.linksCreatedCount()).isEqualTo(1);
        assertThat(run1.unsafeReferenceCount()).isZero();

        // Author erroneously places a.mp3 (AUDIO) into Q2's image_url (IMAGE) and service restarts
        insertQuestion(env.jdbc(), q2, quizId, 2, null, "/ms/v1/contents/media/a.mp3");

        LegacyMediaVerifierService verifier2 = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult run2 = verifier2.verify();
        assertThat(run2.markedQuarantinedCount()).isZero();
        assertThat(run2.processedCount()).isZero();
        assertThat(run2.linksCreatedCount()).isZero();
        assertThat(run2.unsafeReferenceCount()).isEqualTo(1);

        QuizMediaRecord mediaA = env.repository().findAllQuizMediaByFileName().get("a.mp3");
        assertThat(mediaA.status()).isEqualTo(QuizMediaStatus.READY);
        assertThat(mediaA.kind()).isEqualTo(QuizMediaKind.AUDIO);
        var activeLinksAfterRun2 = env.repository().findActiveLinksByMediaId(mediaA.mediaId());
        assertThat(activeLinksAfterRun2).hasSize(1);
        assertThat(activeLinksAfterRun2.get(0).questionId()).isEqualTo(q1);
        assertThat(activeLinksAfterRun2.get(0).role()).isEqualTo(QuizMediaKind.AUDIO);

        // Adding a valid AUDIO reference on Q3 while Q2's mismatched IMAGE reference remains:
        // only Q3's AUDIO link is created, Q2 gets no link, a.mp3 stays READY
        insertQuestion(env.jdbc(), q3, quizId, 3, "/ms/v1/contents/media/a.mp3", null);
        LegacyVerificationResult run3 = verifier2.verify();
        assertThat(run3.markedQuarantinedCount()).isZero();
        assertThat(run3.linksCreatedCount()).isEqualTo(1);
        assertThat(run3.unsafeReferenceCount()).isEqualTo(1);

        assertThat(env.repository().findAllQuizMediaByFileName().get("a.mp3").status())
                .isEqualTo(QuizMediaStatus.READY);
        assertThat(env.repository().findActiveLinksByMediaId(mediaA.mediaId()))
                .extracting(l -> l.questionId() + ":" + l.role())
                .containsExactlyInAnyOrder(q1 + ":AUDIO", q3 + ":AUDIO");

        // Subsequent pass is idempotent (no re-processing)
        LegacyVerificationResult run4 = verifier2.verify();
        assertThat(run4.processedCount()).isZero();
        assertThat(run4.linksCreatedCount()).isZero();
        assertThat(run4.unsafeReferenceCount()).isEqualTo(1);
    }

    @Test
    void quarantinedRecheckResumesWithCursorAndPromotesRepairedFileBeyondBatchLimit(@TempDir Path mediaDir)
            throws Exception {
        SchemaEnv env = newMigratedSchema();
        UUID quizId = UUID.randomUUID();
        insertQuiz(env.jdbc(), quizId, "Quarantine Batch Quiz", 1, false, true);

        // Create 5 referenced legacy files that are all initially corrupted -> QUARANTINED
        for (int i = 1; i <= 5; i++) {
            String name = String.format("q-%02d.mp3", i);
            Files.write(mediaDir.resolve(name), ("corrupt-" + i).getBytes(StandardCharsets.UTF_8));
            insertQuestion(env.jdbc(), UUID.randomUUID(), quizId, i, "/ms/v1/contents/media/" + name, null);
        }

        LegacyMediaVerifierService initialPass = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 100, Duration.ofSeconds(30), Clock.systemUTC());
        LegacyVerificationResult seed = initialPass.verify();
        assertThat(seed.markedQuarantinedCount()).isEqualTo(5);
        assertThat(seed.hasMore()).isFalse();

        // Operator repairs ONLY the alphabetically last file (q-05.mp3), beyond maxItemsPerRun = 2
        byte[] repairedBytes = validMp3(16);
        Files.write(mediaDir.resolve("q-05.mp3"), repairedBytes);

        LegacyMediaVerifierService bounded = new LegacyMediaVerifierService(
                env.repository(), mediaDir, MediaValidators.Limits.defaults(), 2, Duration.ofSeconds(30), Clock.systemUTC());

        // Pass 1 checks q-01, q-02 -> still invalid, hasMore=true (3 unvisited quarantined remain)
        LegacyVerificationResult p1 = bounded.verify();
        assertThat(p1.processedCount()).isEqualTo(2);
        assertThat(p1.promotedFromQuarantinedCount()).isZero();
        assertThat(p1.hasMore()).isTrue();
        assertThat(p1.pendingRemainingCount()).isEqualTo(3);

        // Pass 2 resumes at q-03, q-04 -> still invalid, hasMore=true (1 unvisited quarantined remains)
        LegacyVerificationResult p2 = bounded.verify();
        assertThat(p2.processedCount()).isEqualTo(2);
        assertThat(p2.promotedFromQuarantinedCount()).isZero();
        assertThat(p2.hasMore()).isTrue();
        assertThat(p2.pendingRemainingCount()).isEqualTo(1);

        // Pass 3 resumes at q-05 -> promoted QUARANTINED -> READY + link created, cycle complete (hasMore=false)
        LegacyVerificationResult p3 = bounded.verify();
        assertThat(p3.processedCount()).isEqualTo(1);
        assertThat(p3.promotedFromQuarantinedCount()).isEqualTo(1);
        assertThat(p3.linksCreatedCount()).isEqualTo(1);
        assertThat(p3.hasMore()).isFalse();
        assertThat(p3.pendingRemainingCount()).isZero();
        assertThat(p3.transitions()).anySatisfy(t -> {
            assertThat(t.fileName()).isEqualTo("q-05.mp3");
            assertThat(t.fromStatus()).isEqualTo(QuizMediaStatus.QUARANTINED);
            assertThat(t.toStatus()).isEqualTo(QuizMediaStatus.READY);
        });

        Map<String, QuizMediaRecord> allMedia = env.repository().findAllQuizMediaByFileName();
        QuizMediaRecord promoted = allMedia.get("q-05.mp3");
        assertThat(promoted.status()).isEqualTo(QuizMediaStatus.READY);
        assertThat(promoted.sha256()).isEqualTo(sha256Hex(repairedBytes));
        assertThat(env.repository().findActiveLinksByMediaId(promoted.mediaId())).hasSize(1);
        for (int i = 1; i <= 4; i++) {
            QuizMediaRecord stillQuarantined = allMedia.get(String.format("q-%02d.mp3", i));
            assertThat(stillQuarantined.status()).isEqualTo(QuizMediaStatus.QUARANTINED);
            assertThat(env.repository().findActiveLinksByMediaId(stillQuarantined.mediaId())).isEmpty();
        }

        // Cursor wrapped back to null after full cycle: repairing q-01.mp3 is picked up on the next cycle
        Files.write(mediaDir.resolve("q-01.mp3"), repairedBytes);
        LegacyVerificationResult p4 = bounded.verify();
        assertThat(p4.promotedFromQuarantinedCount()).isEqualTo(1);
        assertThat(p4.linksCreatedCount()).isEqualTo(1);
        assertThat(env.repository().findAllQuizMediaByFileName().get("q-01.mp3").status())
                .isEqualTo(QuizMediaStatus.READY);
    }

    private static void insertQuiz(JdbcTemplate jdbc, UUID quizId, String title, int part, boolean premium, boolean published) {
        jdbc.update("""
                INSERT INTO toeic_quizzes (quiz_id, title, part, premium, published)
                VALUES (?, ?, ?, ?, ?)
                """, quizId, title, part, premium, published);
    }

    private static void insertQuestion(JdbcTemplate jdbc, UUID questionId, UUID quizId, int position,
                                       String audioUrl, String imageUrl) {
        jdbc.update("""
                INSERT INTO toeic_questions
                    (question_id, quiz_id, position, prompt, option_a, option_b, option_c, option_d,
                     correct_choice, explanation, audio_url, image_url)
                VALUES (?, ?, ?, 'Prompt', 'A', 'B', 'C', 'D', 'A', 'Explanation', ?, ?)
                """, questionId, quizId, position, audioUrl, imageUrl);
    }

    private static Map<String, String> snapshotDir(Path dir) throws Exception {
        Map<String, String> result = new TreeMap<>();
        try (var stream = Files.list(dir)) {
            for (Path p : stream.toList()) {
                if (Files.isRegularFile(p)) {
                    result.put(p.getFileName().toString(), sha256Hex(Files.readAllBytes(p)));
                }
            }
        }
        return result;
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(md.digest(bytes));
    }

    private static byte[] validMp3(int frames) {
        int frameLength = 417;
        byte[] audio = new byte[frameLength * frames];
        for (int offset = 0; offset < audio.length; offset += frameLength) {
            audio[offset] = (byte) 0xff;
            audio[offset + 1] = (byte) (0xe3 | (3 << 3));
            audio[offset + 2] = (byte) 0x90;
        }
        return audio;
    }

    private static byte[] validWav(int dataBytes) {
        byte[] format = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putShort((short) 1).putShort((short) 1).putInt(8000).putInt(16000)
                .putShort((short) 2).putShort((short) 16).array();
        byte[] fmtChunk = chunk("fmt ", format);
        byte[] dataChunk = chunk("data", new byte[dataBytes]);
        byte[] body = new byte[fmtChunk.length + dataChunk.length];
        System.arraycopy(fmtChunk, 0, body, 0, fmtChunk.length);
        System.arraycopy(dataChunk, 0, body, fmtChunk.length, dataChunk.length);
        return ByteBuffer.allocate(12 + body.length).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".getBytes(StandardCharsets.US_ASCII))
                .putInt(4 + body.length)
                .put("WAVE".getBytes(StandardCharsets.US_ASCII))
                .put(body)
                .array();
    }

    private static byte[] validPng() throws IOException {
        var out = new ByteArrayOutputStream();
        var img = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        assertThat(ImageIO.write(img, "png", out)).isTrue();
        return out.toByteArray();
    }

    private static byte[] validJpeg() throws IOException {
        var out = new ByteArrayOutputStream();
        var img = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        assertThat(ImageIO.write(img, "jpeg", out)).isTrue();
        return out.toByteArray();
    }

    private static byte[] validWebp() {
        byte[] vp8l = chunk("VP8L", HexFormat.of().parseHex("2f02400000071011fd0f4444ff03"));
        return ByteBuffer.allocate(12 + vp8l.length).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".getBytes(StandardCharsets.US_ASCII))
                .putInt(4 + vp8l.length)
                .put("WEBP".getBytes(StandardCharsets.US_ASCII))
                .put(vp8l)
                .array();
    }

    private static byte[] chunk(String name, byte[] body) {
        return ByteBuffer.allocate(8 + body.length + (body.length & 1)).order(ByteOrder.LITTLE_ENDIAN)
                .put(name.getBytes(StandardCharsets.US_ASCII))
                .putInt(body.length)
                .put(body)
                .array();
    }
}
