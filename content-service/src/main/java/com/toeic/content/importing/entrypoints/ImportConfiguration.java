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
import com.toeic.content.importing.service.ExamImportCancellation;
import com.toeic.content.importing.service.ExamImportReconciler;
import com.toeic.content.importing.service.ExamImportService;
import com.toeic.content.importing.service.ExamImportSweeper;
import com.toeic.content.importing.service.ExamCommitWriter;
import com.toeic.content.importing.service.ImportLimitsConfig;
import com.toeic.content.provenance.adapters.SourceApprovalRegistryLoader;
import com.toeic.content.provenance.core.SourceApprovalEntry;
import com.toeic.content.provenance.core.SourceApprovalMatcher;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.core.SourceKind;
import com.toeic.content.provenance.data.SourceApprovalRegistrySyncService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(ImportProperties.class)
public class ImportConfiguration {
    private static final Logger log = LoggerFactory.getLogger(ImportConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(SourceApprovalRegistry.class)
    @ConditionalOnProperty(name = "import.exam.enabled", havingValue = "true")
    public SourceApprovalRegistry sourceApprovalRegistry(ImportProperties properties) {
        SourceApprovalRegistryLoader loader = new SourceApprovalRegistryLoader();
        SourceApprovalRegistry production = loader.loadFromClasspath(
                SourceApprovalRegistrySyncService.DEFAULT_REGISTRY_RESOURCE);
        for (SourceApprovalEntry entry : production.entries()) {
            if (entry.kind() == SourceKind.SYNTHETIC_TEST) {
                throw new IllegalStateException(
                        "Production source approval registry must not contain SYNTHETIC_TEST entries: "
                                + entry.sourceId() + "@" + entry.revision());
            }
        }
        if (!properties.isAllowSyntheticSources()) {
            if (properties.getSyntheticRegistryJson() != null && !properties.getSyntheticRegistryJson().isBlank()) {
                log.warn("IMPORT_ALLOW_SYNTHETIC_SOURCES is false; ignoring IMPORT_SYNTHETIC_REGISTRY_JSON");
            }
            return production;
        }
        log.warn("SYNTHETIC SOURCES ENABLED - NOT FOR PRODUCTION");
        if (properties.getSyntheticRegistryJson() == null || properties.getSyntheticRegistryJson().isBlank()) {
            throw new IllegalStateException(
                    "IMPORT_SYNTHETIC_REGISTRY_JSON must not be blank when IMPORT_ALLOW_SYNTHETIC_SOURCES=true");
        }
        SourceApprovalRegistry synthetic = loader.loadSyntheticFromJson(
                properties.getSyntheticRegistryJson());
        List<SourceApprovalEntry> merged = new ArrayList<>(production.entries().size() + synthetic.entries().size());
        merged.addAll(production.entries());
        merged.addAll(synthetic.entries());
        return new SourceApprovalRegistry(merged);
    }

    @Bean
    public JdbcImportJobRepository jdbcImportJobRepository(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager) {
        return new JdbcImportJobRepository(jdbcTemplate, transactionManager);
    }

    @Bean
    public ExamImportCancellation examImportCancellation(
            ImportProperties properties, JdbcImportJobRepository repository) {
        return new ExamImportCancellation(repository, properties.getStagingDir());
    }

    @Bean
    public ExamImportSweeper examImportSweeper(
            ImportProperties properties,
            JdbcImportJobRepository repository) {
        return new ExamImportSweeper(repository, resolveOptionalStagingRoot(properties));
    }

    @Bean
    public ExamImportReconciler examImportReconciler(
            ImportProperties properties,
            JdbcImportJobRepository repository) {
        return new ExamImportReconciler(repository, resolveOptionalStagingRoot(properties), Clock.systemUTC());
    }

    @Bean
    @ConditionalOnProperty(name = "import.exam.sweeper-enabled", havingValue = "true", matchIfMissing = true)
    public ExamImportRecoveryScheduler examImportRecoveryScheduler(
            ImportProperties properties,
            ExamImportSweeper sweeper,
            ExamImportReconciler reconciler) {
        properties.validateRecoveryConfig();
        return new ExamImportRecoveryScheduler(sweeper, reconciler);
    }

    private static Path resolveOptionalStagingRoot(ImportProperties properties) {
        String dir = properties.getStagingDir();
        if (dir == null || dir.isBlank()) {
            return null;
        }
        return Path.of(dir).toAbsolutePath().normalize();
    }

    @Bean(destroyMethod = "close")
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
                new SourceApprovalMatcher(properties.isAllowSyntheticSources()),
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
