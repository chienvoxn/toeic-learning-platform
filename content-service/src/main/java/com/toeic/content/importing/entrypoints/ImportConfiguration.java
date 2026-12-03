package com.toeic.content.importing.entrypoints;

import com.toeic.content.data.persistence.ContentProvenanceRepository;
import com.toeic.content.data.persistence.ContentSourceRepository;
import com.toeic.content.data.persistence.QuizWriter;
import com.toeic.content.importing.adapters.StagingStore;
import com.toeic.content.importing.core.ImportPackageException;
import com.toeic.content.importing.core.SafeZipReader;
import com.toeic.content.importing.data.JdbcImportJobRepository;
import com.toeic.content.importing.examschema.ExamPackageValidator;
import com.toeic.content.importing.examschema.ExamValidationLimits;
import com.toeic.content.importing.service.ExamImportService;
import com.toeic.content.importing.service.ExamCommitWriter;
import com.toeic.content.importing.service.ImportLimitsConfig;
import com.toeic.content.provenance.adapters.SourceApprovalRegistryLoader;
import com.toeic.content.provenance.core.SourceApprovalMatcher;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.data.SourceApprovalRegistrySyncService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
@EnableConfigurationProperties(ImportProperties.class)
public class ImportConfiguration {

    @Bean
    @ConditionalOnProperty(name = "import.exam.enabled", havingValue = "true")
    public SourceApprovalRegistry sourceApprovalRegistry() {
        return new SourceApprovalRegistryLoader()
                .loadFromClasspath(SourceApprovalRegistrySyncService.DEFAULT_REGISTRY_RESOURCE);
    }

    @Bean
    @ConditionalOnProperty(name = "import.exam.enabled", havingValue = "true")
    public JdbcImportJobRepository jdbcImportJobRepository(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager) {
        return new JdbcImportJobRepository(jdbcTemplate, transactionManager);
    }

    @Bean
    @ConditionalOnProperty(name = "import.exam.enabled", havingValue = "true")
    public ExamImportService examImportService(
            ImportProperties properties,
            JdbcImportJobRepository repository,
            SourceApprovalRegistry sourceRegistry,
            QuizWriter quizzes,
            ContentProvenanceRepository provenance,
            ContentSourceRepository sources,
            PlatformTransactionManager transactionManager) throws ImportPackageException {
        properties.validateWhenEnabled();
        Path stagingRoot = Path.of(properties.getStagingDir()).toAbsolutePath().normalize();
        SafeZipReader.Limits archiveLimits = new SafeZipReader.Limits(
                properties.getMaxPackageBytes(),
                properties.getMaxExtractedBytes(),
                properties.getMaxEntries(),
                properties.getMaxExtractedBytes(),
                properties.getMaxRatio()
        );
        ImportLimitsConfig limits = new ImportLimitsConfig(
                properties.getMaxPackageBytes(),
                properties.getMinFreeBytes(),
                Duration.ofHours(properties.getStagingTtlHours()),
                ExamValidationLimits.defaults(),
                archiveLimits,
                ImportLimitsConfig.DEFAULT_PREVIEW_PAGE_SIZE
        );
        StagingStore stagingStore = new StagingStore(
                stagingRoot,
                properties.getMaxPackageBytes(),
                properties.getMinFreeBytes()
        );
        return new ExamImportService(
                repository,
                stagingStore,
                stagingRoot,
                sourceRegistry,
                new SourceApprovalMatcher(),
                new ExamPackageValidator(),
                new SafeZipReader(archiveLimits),
                limits,
                Clock.systemUTC(),
                new ExamCommitWriter(repository, quizzes, provenance, sources, transactionManager),
                properties.getLeaseSeconds()
        );
    }

    @Bean
    @ConditionalOnProperty(name = "import.exam.enabled", havingValue = "true")
    public ApplicationRunner importStartupInitializer(
            ImportProperties properties,
            JdbcImportJobRepository repository) {
        return args -> {
            properties.validateWhenEnabled();
            Path stagingRoot = Path.of(properties.getStagingDir()).toAbsolutePath().normalize();
            try {
                Files.createDirectories(stagingRoot);
            } catch (Exception ex) {
                throw new IllegalStateException("Cannot create import staging directory: " + stagingRoot, ex);
            }
            if (!Files.isDirectory(stagingRoot) || !Files.isWritable(stagingRoot)) {
                throw new IllegalStateException("Import staging directory is not writable: " + stagingRoot);
            }
            repository.ensureSlots(properties.getMaxConcurrent());
        };
    }
}
