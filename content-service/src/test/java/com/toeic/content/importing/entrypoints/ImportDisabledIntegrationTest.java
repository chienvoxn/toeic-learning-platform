package com.toeic.content.importing.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.importing.service.ExamImportReconciler;
import com.toeic.content.importing.service.ExamImportService;
import com.toeic.content.importing.service.ExamImportSweeper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ImportDisabledIntegrationTest {

    @TempDir
    static Path staging;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:55433/content_db"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USER", "postgres"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", "postgres"));
        registry.add("auth.jwt-secret", () -> "test-jwt-secret-at-least-32-characters-long");
        registry.add("services.internal-key", () -> "test-internal-key");
        registry.add("import.exam.enabled", () -> "false");
        registry.add("import.exam.staging-dir", () -> staging.toString());
    }

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ExamImportSweeper sweeper;

    @Autowired
    private ExamImportReconciler reconciler;

    @Autowired(required = false)
    private ExamImportService importService;

    @Test
    void sweeperAndReconcilerStillRunWhenExamImportDisabled() throws Exception {
        assertThat(importService).isNull();
        assertThat(sweeper).isNotNull();
        assertThat(reconciler).isNotNull();

        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO import_jobs
                    (import_id, kind, owner_user_id, state, package_sha256, package_bytes, expires_at)
                VALUES (?, 'EXAM', ?, 'VALIDATED', repeat('d', 64), 1, now() - interval '10 seconds')
                """, id, UUID.randomUUID());
        Path directory = Files.createDirectory(staging.resolve(id.toString()));
        Files.writeString(directory.resolve("package.zip"), "staged");

        sweeper.sweep();

        assertThat(jdbc.queryForObject("SELECT state FROM import_jobs WHERE import_id = ?", String.class, id))
                .isEqualTo("EXPIRED");
        assertThat(directory).doesNotExist();
    }

    @Test
    void existingJobCanBeCancelledWhenDisabled() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO import_jobs
                    (import_id, kind, owner_user_id, state, package_sha256, package_bytes, expires_at)
                VALUES (?, 'EXAM', ?, 'VALIDATED', repeat('a', 64), 1, now() + interval '1 hour')
                """, id, owner);
        Path directory = Files.createDirectory(staging.resolve(id.toString()));
        Files.writeString(directory.resolve("package.zip"), "staged");

        MockMvcBuilders.webAppContextSetup(wac).build()
                .perform(delete("/ms/v1/contents/imports/" + id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenService.issue(owner, "TEACHER")))
                .andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject("SELECT state FROM import_jobs WHERE import_id = ?", String.class, id))
                .isEqualTo("CANCELLED");
        assertThat(directory).doesNotExist();
    }

    @Test
    void whenDisabled_endpointsReturn401Then404ImportDisabled() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(wac).build();
        String teacherToken = tokenService.issue(UUID.randomUUID(), "TEACHER");
        String learnerToken = tokenService.issue(UUID.randomUUID(), "LEARNER");
        UUID randomId = UUID.randomUUID();

        MockMultipartFile file = new MockMultipartFile(
                "file", "exam.zip", "application/zip", "dummy".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/ms/v1/contents/imports").file(file))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mockMvc.perform(multipart("/ms/v1/contents/imports").file(file)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + learnerToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_DISABLED"))
                .andExpect(jsonPath("$.retryable").value(false));

        mockMvc.perform(get("/ms/v1/contents/imports/" + randomId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_DISABLED"));

        mockMvc.perform(get("/ms/v1/contents/imports/not-a-uuid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"))
                .andExpect(jsonPath("$.details.field").value("importId"));

        mockMvc.perform(get("/ms/v1/contents/imports/" + randomId + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_DISABLED"));

        String commit = "/ms/v1/contents/imports/" + randomId + "/commit";
        mockMvc.perform(post(commit).content("{}")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(commit).header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken).content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_DISABLED"));
    }
}
