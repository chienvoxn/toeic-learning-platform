package com.toeic.content.importing.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.importing.core.Sha256;
import com.toeic.content.provenance.core.ResourceKind;
import com.toeic.content.provenance.core.SourceApprovalEntry;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.core.SourceKind;
import com.toeic.content.provenance.core.ThirdPartyPolicy;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ImportControllerIntegrationTest {

    @TempDir
    static Path tempStagingDir;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        properties(registry, tempStagingDir);
    }

    static void properties(DynamicPropertyRegistry registry, Path stagingDir) {
        registry.add("spring.datasource.url", () -> System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:55433/content_db"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USER", "postgres"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", "postgres"));
        registry.add("auth.jwt-secret", () -> "test-jwt-secret-at-least-32-characters-long");
        registry.add("services.internal-key", () -> "test-internal-key");
        registry.add("import.exam.enabled", () -> "true");
        registry.add("import.exam.allow-synthetic-sources", () -> "true");
        registry.add("import.exam.synthetic-registry-json",
                () -> "{\"entries\":[]}");
        registry.add("import.exam.staging-dir", () -> stagingDir.toAbsolutePath().toString());
        registry.add("import.exam.max-concurrent", () -> "3");
        registry.add("import.exam.max-package-bytes", () -> "1048576");
        registry.add("import.exam.min-free-bytes", () -> "0");
    }

    @TestConfiguration
    static class TestRegistryConfig {
        @Bean
        @Primary
        SourceApprovalRegistry testSourceApprovalRegistry() {
            return new SourceApprovalRegistry(
                    List.of(new SourceApprovalEntry(
                            "synthetic-test-source",
                            "1",
                            SourceKind.SYNTHETIC_TEST,
                            "CC-BY-4.0",
                            "0".repeat(64),
                            true,
                            Set.of(ResourceKind.EXAM),
                            ThirdPartyPolicy.DENY,
                            "TEST-APPROVAL-1",
                            OffsetDateTime.parse("2026-12-03T00:00:00Z")
                    ))
            );
        }
    }

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void startupEnsuresSlots() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM import_slots", Integer.class);
        assertThat(count).isGreaterThanOrEqualTo(3);
    }

    @Test
    void propertiesValidation_failsFastOnInvalidValues() {
        ImportProperties invalid = new ImportProperties();
        invalid.setEnabled(true);
        invalid.setMaxPackageBytes(0);
        assertThatThrownBy(invalid::validateWhenEnabled).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void happyPath_uploadGetReportAndPreview_matchesAppendix18() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(wac).build();
        UUID teacherId = UUID.randomUUID();
        UUID otherTeacherId = UUID.randomUUID();
        String teacherToken = tokenService.issue(teacherId, "TEACHER");
        String otherToken = tokenService.issue(otherTeacherId, "TEACHER");
        String learnerToken = tokenService.issue(UUID.randomUUID(), "LEARNER");

        byte[] zipBytes = buildSyntheticExamZip("SECRETANSWER-xyz-" + UUID.randomUUID());
        MockMultipartFile file = new MockMultipartFile("file", "exam.zip", "application/zip", zipBytes);

        // 403 for learner without content:write
        mockMvc.perform(multipart("/ms/v1/contents/imports").file(file)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + learnerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 201 VALIDATED
        MvcResult createResult = mockMvc.perform(multipart("/ms/v1/contents/imports").file(file)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.kind").value("EXAM"))
                .andExpect(jsonPath("$.duplicate").doesNotExist())
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String importId = createdJson.get("importId").asText();
        if (!"VALIDATED".equals(createdJson.get("state").asText())) {
            String detailBody = mockMvc.perform(get("/ms/v1/contents/imports/" + importId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                    .andReturn().getResponse().getContentAsString();
            throw new AssertionError("Expected VALIDATED but got: " + createdJson + " detail=" + detailBody);
        }
        assertThat(createdJson.get("packageSha256Prefix").asText()).hasSize(12);
        assertThat(createdJson.path("summary").path("countsByPart").path("5").asInt()).isEqualTo(1);

        // 200 duplicate=true
        mockMvc.perform(multipart("/ms/v1/contents/imports").file(file)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importId").value(importId))
                .andExpect(jsonPath("$.duplicate").value(true));

        // 404 IMPORT_NOT_FOUND for other owner (same shape as unknown)
        mockMvc.perform(get("/ms/v1/contents/imports/" + importId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMPORT_NOT_FOUND"));

        // GET job detail + report (no secret answer)
        MvcResult detailResult = mockMvc.perform(get("/ms/v1/contents/imports/" + importId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.importId").value(importId))
                .andExpect(jsonPath("$.report.schemaVersion").value(1))
                .andExpect(jsonPath("$.report.source.approved").value(true))
                .andReturn();
        assertThat(detailResult.getResponse().getContentAsString()).doesNotContain("SECRETANSWER-xyz");

        // GET preview (includes answer, no-store, no noCache field)
        MvcResult previewResult = mockMvc.perform(get("/ms/v1/contents/imports/" + importId + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.importId").value(importId))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.questions[0].correct").value("B"))
                .andExpect(jsonPath("$.noCache").doesNotExist())
                .andReturn();
        assertThat(previewResult.getResponse().getContentAsString()).contains("SECRETANSWER-xyz");

        // GET preview out-of-range page -> 400 INVALID_PARAMETER
        mockMvc.perform(get("/ms/v1/contents/imports/" + importId + "/preview?page=99")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
    }

    @Test
    void transportErrors_nonZipAndTooLarge() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(wac).build();
        String teacherToken = tokenService.issue(UUID.randomUUID(), "TEACHER");

        MockMultipartFile notAZip = new MockMultipartFile(
                "file", "bad.zip", "application/zip", "not-a-zip-content".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/ms/v1/contents/imports").file(notAZip)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IMPORT_NOT_A_PACKAGE"));

        byte[] tooLargeBytes = new byte[1_048_577];
        MockMultipartFile tooLarge = new MockMultipartFile(
                "file", "big.zip", "application/zip", tooLargeBytes);
        mockMvc.perform(multipart("/ms/v1/contents/imports").file(tooLarge)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("IMPORT_PACKAGE_TOO_LARGE"));
    }

    static byte[] buildSyntheticExamZip(String uniqueMarker) throws Exception {
        String itemId = "q1-" + uniqueMarker;
        byte[] questionsBytes = """
                [
                  {
                    "sourceItemId": "%s",
                    "quizKey": "part5-sample",
                    "part": 5,
                    "position": 1,
                    "groupKey": null,
                    "prompt": "Choose the best word to complete the sentence.",
                    "options": [
                      {"key": "A", "text": "option A"},
                      {"key": "B", "text": "option B"},
                      {"key": "C", "text": "option C"},
                      {"key": "D", "text": "option D"}
                    ],
                    "passageRef": null,
                    "explanation": {
                      "vi": "Giai thich %s",
                      "en": "Explanation %s"
                    },
                    "provenance": {"transform": []}
                  }
                ]
                """.formatted(itemId, uniqueMarker, uniqueMarker).getBytes(StandardCharsets.UTF_8);
        byte[] answerKeyBytes = """
                [
                  {
                    "sourceItemId": "%s",
                    "correct": "B"
                  }
                ]
                """.formatted(itemId).getBytes(StandardCharsets.UTF_8);
        byte[] licenseBytes = "CC-BY-4.0 synthetic test license".getBytes(StandardCharsets.UTF_8);

        Sha256.Result qHash = Sha256.digest(new java.io.ByteArrayInputStream(questionsBytes));
        Sha256.Result aHash = Sha256.digest(new java.io.ByteArrayInputStream(answerKeyBytes));
        Sha256.Result lHash = Sha256.digest(new java.io.ByteArrayInputStream(licenseBytes));

        String manifest = """
                {
                  "schemaVersion": 1,
                  "kind": "EXAM",
                  "packageId": "pkg-synthetic-1",
                  "source": {
                    "sourceId": "synthetic-test-source",
                    "revision": "1",
                    "retrievedAt": "2026-12-03T00:00:00Z",
                    "url": "https://example.invalid/synthetic"
                  },
                  "quizzes": [
                    {
                      "quizKey": "part5-sample",
                      "title": "Synthetic Part 5",
                      "part": 5,
                      "premium": false,
                      "questionCount": 1
                    }
                  ],
                  "files": [
                    {"path": "questions.json", "sha256": "%s", "bytes": %d},
                    {"path": "answer-key.json", "sha256": "%s", "bytes": %d},
                    {"path": "LICENSE.txt", "sha256": "%s", "bytes": %d}
                  ],
                  "transforms": []
                }
                """.formatted(qHash.sha256(), qHash.bytes(), aHash.sha256(), aHash.bytes(), lHash.sha256(), lHash.bytes());

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(manifest.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("questions.json"));
            zos.write(questionsBytes);
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("answer-key.json"));
            zos.write(answerKeyBytes);
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("LICENSE.txt"));
            zos.write(licenseBytes);
            zos.closeEntry();
        }
        return baos.toByteArray();
    }
}
