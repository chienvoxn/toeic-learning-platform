package com.toeic.interaction.listening.adapters;

import com.toeic.interaction.listening.core.ExerciseRepository;
import com.toeic.interaction.listening.core.ExerciseService;
import com.toeic.interaction.listening.core.ExerciseSettings;
import com.toeic.interaction.listening.core.ExerciseSnapshotPort;
import com.toeic.interaction.listening.core.LessonAccessPort;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class ExerciseConfiguration {
    @Bean
    @ConditionalOnMissingBean(Clock.class)
    Clock exerciseClock() {
        return Clock.systemUTC();
    }

    @Bean
    ExerciseSettings exerciseSettings(
            @Value("${listening.exercise.attempts-per-hour}") int attemptsPerHour,
            @Value("${listening.exercise.max-submitted-per-lesson}") int maxSubmittedPerLesson,
            @Value("${listening.exercise.attempt-ttl-hours}") int attemptTtlHours) {
        return new ExerciseSettings(attemptsPerHour, maxSubmittedPerLesson, attemptTtlHours);
    }

    @Bean
    ExerciseService exerciseService(ExerciseRepository repository, ExerciseSnapshotPort snapshots,
                                    LessonAccessPort lessonAccess, ExerciseSettings settings,
                                    PlatformTransactionManager transactions, Clock clock) {
        TransactionTemplate writes = new TransactionTemplate(transactions);
        TransactionTemplate reads = new TransactionTemplate(transactions);
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return new ExerciseService(repository, snapshots, lessonAccess, settings, writes, reads, clock);
    }

    @Bean
    Cleanup exerciseCleanup(ExerciseService exercises) {
        return new Cleanup(exercises);
    }

    static class Cleanup {
        private final ExerciseService exercises;

        Cleanup(ExerciseService exercises) {
            this.exercises = exercises;
        }

        @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1H")
        void run() {
            exercises.cleanup();
        }
    }
}
