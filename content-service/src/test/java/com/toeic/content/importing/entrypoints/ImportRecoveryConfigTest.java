package com.toeic.content.importing.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.toeic.content.importing.service.ExamImportReconciler;
import com.toeic.content.importing.service.ExamImportSweeper;
import java.util.Map;
import org.junit.jupiter.api.Test;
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
}
