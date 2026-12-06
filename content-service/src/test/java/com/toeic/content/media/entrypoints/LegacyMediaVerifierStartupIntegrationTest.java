package com.toeic.content.media.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;

import com.toeic.content.media.core.QuizMediaRecord;
import com.toeic.content.media.core.QuizMediaStatus;
import com.toeic.content.media.data.JdbcQuizMediaRepository;
import com.toeic.content.media.service.LegacyMediaReportService;
import com.toeic.content.media.service.LegacyMediaVerifierService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "TOEIC_CONTENT_TEST_DB_URL", matches = "jdbc:postgresql:.*")
class LegacyMediaVerifierStartupIntegrationTest {

    @TempDir
    static Path tempMediaDir;

    private static String testSchema;
    private static String dbUrl;
    private static String dbUser;
    private static String dbPassword;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws IOException {
        dbUrl = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        dbUser = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        dbPassword = System.getenv().getOrDefault("TOEIC_CONTENT_TEST_DB_PASSWORD", "");
        if (!dbUrl.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+")) {
            throw new IllegalArgumentException("Use a loopback phase3b_* PostgreSQL test database");
        }
        testSchema = "media_startup_it_" + UUID.randomUUID().toString().replace("-", "");

        // Pre-seed a V12 schema with legacy question media before Spring Boot starts & runs V13 + M1 runner
        Flyway.configure().dataSource(dbUrl, dbUser, dbPassword).schemas(testSchema).target("12").load().migrate();
        JdbcTemplate seedJdbc = new JdbcTemplate(
                new DriverManagerDataSource(dbUrl + "?currentSchema=" + testSchema, dbUser, dbPassword));
        UUID quizId = UUID.randomUUID();
        seedJdbc.update("INSERT INTO toeic_quizzes (quiz_id, title, part, premium, published) VALUES (?, 'Startup Legacy', 1, false, true)", quizId);
        seedJdbc.update("""
                INSERT INTO toeic_questions
                    (question_id, quiz_id, position, prompt, option_a, option_b, option_c, option_d,
                     correct_choice, explanation, audio_url)
                VALUES (?, ?, 1, 'Q1', 'A', 'B', 'C', 'D', 'A', 'Exp', '/ms/v1/contents/media/startup-valid.mp3')
                """, UUID.randomUUID(), quizId);
        Files.write(tempMediaDir.resolve("startup-valid.mp3"), validMp3(16));
        Files.write(tempMediaDir.resolve("startup-orphan.bin"), new byte[]{1, 2, 3, 4});

        registry.add("spring.datasource.url", () -> dbUrl + "?currentSchema=" + testSchema);
        registry.add("spring.datasource.username", () -> dbUser);
        registry.add("spring.datasource.password", () -> dbPassword);
        registry.add("spring.flyway.schemas", () -> testSchema);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> testSchema);
        registry.add("auth.jwt-secret", () -> "test-jwt-secret-at-least-32-characters-long");
        registry.add("services.internal-key", () -> "test-internal-key");
        registry.add("media.storage.dir", () -> tempMediaDir.toAbsolutePath().toString());
    }

    @AfterAll
    static void dropSchema() {
        if (dbUrl != null && testSchema != null) {
            new JdbcTemplate(new DriverManagerDataSource(dbUrl, dbUser, dbPassword))
                    .execute("DROP SCHEMA IF EXISTS " + testSchema + " CASCADE");
        }
    }

    @Autowired
    private LegacyMediaReportService reportService;

    @Autowired
    private LegacyMediaVerifierService verifierService;

    @Autowired
    private LegacyMediaVerifierRunner runner;

    @Autowired
    private JdbcQuizMediaRepository repository;

    @Test
    void startupRunnerRunsAsynchronouslyAndVerifiesLegacyMedia() throws Exception {
        assertThat(reportService).isNotNull();
        assertThat(verifierService).isNotNull();
        assertThat(runner).isNotNull();

        // Wait up to 10s for background startup runner to complete verification
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        QuizMediaRecord valid = null;
        QuizMediaRecord orphan = null;
        while (System.nanoTime() < deadline) {
            var all = repository.findAllQuizMediaByFileName();
            valid = all.get("startup-valid.mp3");
            orphan = all.get("startup-orphan.bin");
            if (valid != null && orphan != null) {
                break;
            }
            Thread.sleep(50);
        }

        assertThat(valid).isNotNull();
        assertThat(valid.status()).isEqualTo(QuizMediaStatus.READY);
        assertThat(valid.uploaderUserId()).isNull();
        assertThat(valid.legacy()).isTrue();
        assertThat(repository.findActiveLinksByMediaId(valid.mediaId())).hasSize(1);

        assertThat(orphan).isNotNull();
        assertThat(orphan.status()).isEqualTo(QuizMediaStatus.QUARANTINED);
        assertThat(orphan.uploaderUserId()).isNull();
        assertThat(orphan.legacy()).isTrue();
    }

    @Test
    void startupRunnerDoesNotBlockCallingThreadEvenWhenVerifierIsSlow() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<String> workerThreadName = new AtomicReference<>();

        LegacyMediaVerifierRunner isolated = new LegacyMediaVerifierRunner(() -> {
            workerThreadName.set(Thread.currentThread().getName());
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                finished.countDown();
            }
            return com.toeic.content.media.core.LegacyVerificationResult.skippedLocked();
        }, Duration.ofSeconds(1));

        try {
            long t0 = System.nanoTime();
            isolated.onApplicationReady();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

            assertThat(elapsedMs).as("onApplicationReady must return immediately without blocking").isLessThan(500);
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(workerThreadName.get()).isNotEqualTo(Thread.currentThread().getName());
            release.countDown();
            assertThat(finished.await(2, TimeUnit.SECONDS)).isTrue();
        } finally {
            isolated.shutdown();
        }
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
}
