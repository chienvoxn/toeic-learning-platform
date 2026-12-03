package com.toeic.content.importing.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;

import com.toeic.content.data.persistence.QuizWriter;
import com.toeic.content.importing.service.ExamImportService;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Verifies that when {@code import.exam.enabled=true}, all production beans required by
 * import & commit wire cleanly without any {@code @Primary} or {@code @TestConfiguration} overrides.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ImportProductionWiringIntegrationTest {

    @TempDir
    static Path tempStagingDir;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv().getOrDefault("DB_URL", "jdbc:postgresql://127.0.0.1:55433/phase3b_content_test"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USER", "postgres"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", "postgres"));
        registry.add("auth.jwt-secret", () -> "test-jwt-secret-at-least-32-characters-long");
        registry.add("services.internal-key", () -> "test-internal-key");
        registry.add("import.exam.enabled", () -> "true");
        registry.add("import.exam.staging-dir", () -> tempStagingDir.toAbsolutePath().toString());
    }

    @Autowired
    private ImportController importController;

    @Autowired
    private ExamImportService examImportService;

    @Autowired
    private SourceApprovalRegistry sourceApprovalRegistry;

    @Autowired
    private QuizWriter quizWriter;

    @Test
    void contextLoadsWithAllProductionImportAndCommitBeans() {
        assertThat(importController).isNotNull();
        assertThat(examImportService).isNotNull();
        assertThat(sourceApprovalRegistry).isNotNull();
        assertThat(quizWriter).isNotNull();
    }
}
