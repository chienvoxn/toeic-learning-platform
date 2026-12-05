package com.toeic.content.importing.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.toeic.content.importing.data.JdbcImportJobRepository;
import com.toeic.content.importing.service.ExamImportReconciler;
import com.toeic.content.importing.service.ExamImportSweeper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

class ImportRecoveryConfigTest {

    @Configuration
    @EnableConfigurationProperties(ImportProperties.class)
    static class StubInfrastructureConfig {
        @Bean
        JdbcTemplate jdbcTemplate() {
            return mock(JdbcTemplate.class);
        }

        @Bean
        PlatformTransactionManager platformTransactionManager() {
            return mock(PlatformTransactionManager.class);
        }
    }

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(StubInfrastructureConfig.class, ImportConfiguration.class)
            .withInitializer(ctx -> {
                try {
                    ctx.getEnvironment().getPropertySources().addLast(
                            new ResourcePropertySource(new ClassPathResource("application.properties")));
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            })
            .withPropertyValues(
                    "DB_PASSWORD=test-pw",
                    "JWT_SECRET=test-jwt-secret-at-least-32-characters-long",
                    "INTERNAL_SERVICE_KEY=test-internal-key");

    @Test
    void defaultsAreBoundAndSchedulerIsRegisteredWhenEnvVarsUnset() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            ImportProperties props = context.getBean(ImportProperties.class);
            assertThat(props.isSweeperEnabled()).isTrue();
            assertThat(props.getSweeperIntervalSeconds()).isEqualTo(300);
            assertThat(props.getReconcileIntervalSeconds()).isEqualTo(3600);
            assertThat(context).hasSingleBean(ExamImportSweeper.class);
            assertThat(context).hasSingleBean(ExamImportReconciler.class);
            assertThat(context).hasSingleBean(ExamImportRecoveryScheduler.class);
        });
    }

    @Test
    void documentedEnvVarsBindExplicitlyAndDisableSchedulerWhenFalse() {
        contextRunner
                .withInitializer(ctx -> ctx.getEnvironment().getPropertySources().addFirst(
                        new SystemEnvironmentPropertySource("test-env", Map.of(
                                "IMPORT_SWEEPER_ENABLED", "false",
                                "IMPORT_SWEEPER_INTERVAL_SECONDS", "45",
                                "IMPORT_RECONCILE_INTERVAL_SECONDS", "900"))))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ImportProperties props = context.getBean(ImportProperties.class);
                    assertThat(props.isSweeperEnabled()).isFalse();
                    assertThat(props.getSweeperIntervalSeconds()).isEqualTo(45);
                    assertThat(props.getReconcileIntervalSeconds()).isEqualTo(900);
                    assertThat(context).hasSingleBean(ExamImportSweeper.class);
                    assertThat(context).hasSingleBean(ExamImportReconciler.class);
                    assertThat(context).doesNotHaveBean(ExamImportRecoveryScheduler.class);
                });
    }

    @Test
    void reconcilerBatchesStagingJobLookupsBelowPgParameterLimit(@TempDir Path stagingRoot) throws Exception {
        for (int i = 0; i < 205; i++) {
            Files.createDirectory(stagingRoot.resolve(UUID.randomUUID().toString()));
        }
        JdbcImportJobRepository repo = mock(JdbcImportJobRepository.class);
        when(repo.findJobStatesByIds(anyCollection())).thenReturn(Map.of());
        when(repo.findExpiredCommittingJobIds()).thenReturn(List.of());
        when(repo.findCommittedJobsMissingOutputsOrProvenance()).thenReturn(List.of());
        when(repo.findUnreferencedMovedLedger()).thenReturn(List.of());

        var reconciler = new ExamImportReconciler(repo, stagingRoot, Clock.systemUTC());
        var report = reconciler.reconcile();

        assertThat(report.orphanStaging()).hasSize(205);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<UUID>> batchCaptor = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(repo, times(3)).findJobStatesByIds(batchCaptor.capture());
        assertThat(batchCaptor.getAllValues()).allSatisfy(batch -> assertThat(batch.size()).isLessThanOrEqualTo(100));
    }

    @Test
    void reconcilerContinuesAndRecordsAnomalyWhenOneBatchLookupFails(@TempDir Path stagingRoot) throws Exception {
        for (int i = 0; i < 150; i++) {
            Files.createDirectory(stagingRoot.resolve(UUID.randomUUID().toString()));
        }
        JdbcImportJobRepository repo = mock(JdbcImportJobRepository.class);
        when(repo.findJobStatesByIds(anyCollection()))
                .thenThrow(new RuntimeException("Simulated batch failure"))
                .thenReturn(Map.of());
        UUID expiredJob = UUID.randomUUID();
        when(repo.findExpiredCommittingJobIds()).thenReturn(List.of(expiredJob));
        when(repo.findCommittedJobsMissingOutputsOrProvenance()).thenReturn(List.of());
        when(repo.findUnreferencedMovedLedger()).thenReturn(List.of());

        var reconciler = new ExamImportReconciler(repo, stagingRoot, Clock.systemUTC());
        var report = reconciler.reconcile();

        assertThat(report.orphanStaging())
                .anyMatch(e -> "BATCH_LOOKUP_FAILED".equals(e.reason()))
                .anyMatch(e -> "MISSING_JOB".equals(e.reason()));
        assertThat(report.expiredLeaseCommitting()).containsExactly(expiredJob);
    }

    @Test
    void reconcilerPropagatesConnectionAcquisitionFailureWithoutRetryingRemainingBatches(@TempDir Path stagingRoot)
            throws Exception {
        for (int i = 0; i < 250; i++) {
            Files.createDirectory(stagingRoot.resolve(UUID.randomUUID().toString()));
        }
        JdbcImportJobRepository repo = mock(JdbcImportJobRepository.class);
        when(repo.findJobStatesByIds(anyCollection()))
                .thenThrow(new CannotCreateTransactionException("Connection pool exhausted"));

        var reconciler = new ExamImportReconciler(repo, stagingRoot, Clock.systemUTC());
        assertThatThrownBy(reconciler::reconcile)
                .isInstanceOf(CannotCreateTransactionException.class);
        verify(repo, times(1)).findJobStatesByIds(anyCollection());
    }
}
