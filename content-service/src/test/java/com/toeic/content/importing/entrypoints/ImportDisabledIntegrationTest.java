package com.toeic.content.importing.entrypoints;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.TokenService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ImportDisabledIntegrationTest {

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://localhost:55433/content_db"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USER", "postgres"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", "postgres"));
        registry.add("auth.jwt-secret", () -> "test-jwt-secret-at-least-32-characters-long");
        registry.add("services.internal-key", () -> "test-internal-key");
        registry.add("import.exam.enabled", () -> "false");
    }

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private TokenService tokenService;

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
