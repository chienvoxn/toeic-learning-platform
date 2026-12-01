package com.toeic.interaction.listening.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.toeic.interaction.listening.core.ExerciseRepository.Attempt;
import com.toeic.interaction.listening.core.ExerciseRepository.Status;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ExerciseStatisticsTest {
    @Test
    void averagesRoundedAttemptPercentagesWithEqualWeights() {
        var statistics = ExerciseStatistics.calculate(List.of(submitted(1, 3), submitted(1, 4)), 50);

        assertThat(statistics.trend().get(1).scorePercent()).isEqualByComparingTo("33.3");
        assertThat(statistics.averageScorePercent()).isEqualByComparingTo("29.2");
        assertThat(ExerciseService.score(1, 16)).isEqualByComparingTo("6.3");
    }

    private static Attempt submitted(int correct, int questions) {
        Instant time = Instant.EPOCH;
        return new Attempt(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 0, "Lesson", null, null,
                Status.SUBMITTED, questions, correct, time, time.plusSeconds(60), time);
    }
}
