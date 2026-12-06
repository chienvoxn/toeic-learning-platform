package com.toeic.content.media.entrypoints;

import com.toeic.content.adapters.http.MembershipClient;
import com.toeic.content.media.core.MediaEntitlementPort;
import com.toeic.content.media.core.MediaValidators;
import com.toeic.content.media.data.JdbcQuizMediaRepository;
import com.toeic.content.media.service.LegacyMediaReportService;
import com.toeic.content.media.service.LegacyMediaVerifierService;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
public class QuizMediaConfiguration {

    @Bean
    public MediaEntitlementPort mediaEntitlementPort(MembershipClient membershipClient) {
        return (userId, quizId) -> {
            var status = membershipClient.checkEntitlement(userId);
            if (status == MembershipClient.EntitlementStatus.UNAVAILABLE) {
                throw new IllegalStateException("ENTITLEMENT_UNAVAILABLE");
            }
            return status == MembershipClient.EntitlementStatus.PRO;
        };
    }

    @Bean
    public JdbcQuizMediaRepository jdbcQuizMediaRepository(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager) {
        return new JdbcQuizMediaRepository(jdbcTemplate, transactionManager);
    }

    @Bean
    public LegacyMediaReportService legacyMediaReportService(
            JdbcQuizMediaRepository repository,
            @Value("${media.storage.dir:/var/toeic/media}") String mediaStorageDir) {
        return new LegacyMediaReportService(
                repository,
                Paths.get(mediaStorageDir).toAbsolutePath().normalize(),
                MediaValidators.Limits.defaults());
    }

    @Bean
    public LegacyMediaVerifierService legacyMediaVerifierService(
            JdbcQuizMediaRepository repository,
            @Value("${media.storage.dir:/var/toeic/media}") String mediaStorageDir,
            @Value("${toeic.media.legacy-verifier.max-items-per-run:200}") int maxItemsPerRun,
            @Value("${toeic.media.legacy-verifier.max-duration-seconds:30}") long maxDurationSeconds) {
        Path root = Paths.get(mediaStorageDir).toAbsolutePath().normalize();
        return new LegacyMediaVerifierService(
                repository,
                root,
                MediaValidators.Limits.defaults(),
                maxItemsPerRun,
                Duration.ofSeconds(maxDurationSeconds),
                Clock.systemUTC());
    }

    @Bean
    @ConditionalOnProperty(
            name = "toeic.media.legacy-verifier.startup-enabled",
            havingValue = "true",
            matchIfMissing = true)
    public LegacyMediaVerifierRunner legacyMediaVerifierRunner(
            LegacyMediaVerifierService verifierService,
            @Value("${toeic.media.legacy-verifier.continue-delay-seconds:5}") long continueDelaySeconds) {
        return new LegacyMediaVerifierRunner(
                verifierService::verify,
                Duration.ofSeconds(continueDelaySeconds));
    }
}
