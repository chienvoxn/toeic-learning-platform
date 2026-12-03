package com.toeic.content.importing.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.importing.core.Sha256;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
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
class ImportFailClosedIntegrationTest {

    @TempDir
    static Path tempStagingDir;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:55433/content_db"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USER", "postgres"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", "postgres"));
        registry.add("auth.jwt-secret", () -> "test-jwt-secret-at-least-32-characters-long");
        registry.add("services.internal-key", () -> "test-internal-key");
        registry.add("import.exam.enabled", () -> "true");
        registry.add("import.exam.staging-dir", () -> tempStagingDir.toAbsolutePath().toString());
        registry.add("import.exam.min-free-bytes", () -> "0");
    }

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void productionRegistryIsFailClosed_rejectsUnapprovedSource() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(wac).build();
        String teacherToken = tokenService.issue(UUID.randomUUID(), "TEACHER");

        byte[] zipBytes = buildMinimalZip();
        MockMultipartFile file = new MockMultipartFile("file", "exam.zip", "application/zip", zipBytes);

        MvcResult createResult = mockMvc.perform(multipart("/ms/v1/contents/imports").file(file)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("REJECTED"))
                .andReturn();

        JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
        String importId = created.get("importId").asText();

        MvcResult detailResult = mockMvc.perform(get("/ms/v1/contents/imports/" + importId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.report.source.approved").value(false))
                .andReturn();

        assertThat(detailResult.getResponse().getContentAsString()).contains("SOURCE_NOT_APPROVED");
    }

    private static byte[] buildMinimalZip() throws Exception {
        String itemId = "q1-failclosed-" + UUID.randomUUID();
        byte[] questionsBytes = """
                [
                  {
                    "sourceItemId": "%s",
                    "quizKey": "part5-sample",
                    "part": 5,
                    "position": 1,
                    "groupKey": null,
                    "prompt": "Choose the best word.",
                    "options": [
                      {"key": "A", "text": "option A"},
                      {"key": "B", "text": "option B"},
                      {"key": "C", "text": "option C"},
                      {"key": "D", "text": "option D"}
                    ],
                    "passageRef": null,
                    "explanation": {"vi": "Giai thich", "en": "Explanation"},
                    "provenance": {"transform": []}
                  }
                ]
                """.formatted(itemId).getBytes(StandardCharsets.UTF_8);
        byte[] answerKeyBytes = """
                [{"sourceItemId": "%s", "correct": "B"}]
                """.formatted(itemId).getBytes(StandardCharsets.UTF_8);
        byte[] licenseBytes = "CC-BY-4.0".getBytes(StandardCharsets.UTF_8);

        Sha256.Result qHash = Sha256.digest(new ByteArrayInputStream(questionsBytes));
        Sha256.Result aHash = Sha256.digest(new ByteArrayInputStream(answerKeyBytes));
        Sha256.Result lHash = Sha256.digest(new ByteArrayInputStream(licenseBytes));

        String manifest = """
                {
                  "schemaVersion": 1,
                  "kind": "EXAM",
                  "packageId": "pkg-failclosed-1",
                  "source": {
                    "sourceId": "unapproved-source",
                    "revision": "1",
                    "retrievedAt": "2026-12-03T00:00:00Z",
                    "url": "https://example.invalid/unapproved"
                  },
                  "quizzes": [
                    {"quizKey": "part5-sample", "title": "Part 5", "part": 5, "premium": false, "questionCount": 1}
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
