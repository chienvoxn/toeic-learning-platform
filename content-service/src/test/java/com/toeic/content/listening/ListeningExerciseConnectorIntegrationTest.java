package com.toeic.content.listening;

import static com.toeic.content.listening.ListeningTestFixtures.signingKey;
import static com.toeic.content.listening.entrypoints.ListeningController.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.toeic.content.ContentApplication;
import com.toeic.content.adapters.security.TokenService;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

class ListeningExerciseConnectorIntegrationTest {
    private static final int BODY_LIMIT = 256 * 1024;

    @TempDir Path mediaDirectory;

    @Test
    void rejectsChunkedPutOneByteOverLimitWithoutChangingDatabase() throws Exception {
        String url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        String user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        String password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        boolean configured = url != null && !url.isBlank() && user != null && !user.isBlank() && password != null;
        if (Boolean.parseBoolean(System.getenv("LISTENING_REQUIRE_DB_TESTS"))) {
            assertThat(configured).as("Listening requires all TOEIC_CONTENT_TEST_DB_* variables").isTrue();
        } else {
            assumeTrue(configured, "PostgreSQL fixture is not configured");
        }
        assertThat(url).matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
        String schema = "listening_connector_" + UUID.randomUUID().toString().replace("-", "");
        String schemaUrl = url + "?currentSchema=" + schema;
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(schemaUrl, user, password));
        try (var app = new SpringApplicationBuilder(ContentApplication.class)
                .run("--server.port=0", "--server.address=127.0.0.1", "--spring.main.banner-mode=off",
                        "--spring.datasource.url=" + schemaUrl, "--spring.datasource.username=" + user,
                        "--spring.datasource.password=" + password, "--spring.flyway.schemas=" + schema,
                        "--auth.jwt-secret=" + signingKey(), "--services.internal-key=" + signingKey(),
                        "--listening.enabled=true", "--listening.media-dir=" + mediaDirectory,
                        "--listening.media-signing-key=" + signingKey(), "--listening.youtube-enabled=false")) {
            UUID owner = UUID.randomUUID();
            UUID lesson = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO listening_lessons (lesson_id, owner_user_id, scope, status, source_type,
                        youtube_video_id, youtube_embeddable, youtube_embed_checked_at, title, topic, level,
                        rights_confirmed_at, created_at, updated_at)
                    VALUES (?, ?, 'CATALOG', 'DRAFT', 'YOUTUBE', 'aBcD_123-Xy', true, now(),
                        'Listening practice', 'TRAVEL', 'BEGINNER', now(), now(), now())
                    """, lesson, owner);
            String empty = "{\"version\":0,\"questions\":[]}";
            byte[] oversized = (empty + " ".repeat(BODY_LIMIT + 1 - empty.length()))
                    .getBytes(StandardCharsets.UTF_8);
            var publisher = HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(oversized));
            assertThat(oversized).hasSize(BODY_LIMIT + 1);
            assertThat(publisher.contentLength()).isEqualTo(-1);
            String token = app.getBean(TokenService.class).issue(owner, "TEACHER");
            String port = app.getEnvironment().getRequiredProperty("local.server.port");
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                            + BASE + "/lessons/" + lesson + "/exercises"))
                    .version(HttpClient.Version.HTTP_1_1).timeout(Duration.ofSeconds(20))
                    .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                    .PUT(publisher).build();
            try (var client = HttpClient.newHttpClient()) {
                var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(413);
                assertThat(JsonMapper.builder().build().readTree(response.body()).path("code").asText())
                        .isEqualTo("PAYLOAD_TOO_LARGE");
                assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            }
            assertThat(jdbc.queryForObject("SELECT version FROM listening_lessons WHERE lesson_id = ?",
                    Long.class, lesson)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM listening_exercise_questions WHERE lesson_id = ?",
                    Long.class, lesson)).isZero();
        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }
}
