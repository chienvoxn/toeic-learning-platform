package com.toeic.interaction.listening.core;

import com.toeic.interaction.listening.core.ExerciseRepository.Attempt;
import com.toeic.interaction.listening.core.ExerciseResults.LessonBest;
import com.toeic.interaction.listening.core.ExerciseResults.LevelStats;
import com.toeic.interaction.listening.core.ExerciseResults.Scope;
import com.toeic.interaction.listening.core.ExerciseResults.Statistics;
import com.toeic.interaction.listening.core.ExerciseResults.TopicStats;
import com.toeic.interaction.listening.core.ExerciseResults.TrendPoint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ExerciseStatistics {
    private record Scores(long count, BigDecimal total, BigDecimal best) {
        Scores add(BigDecimal score) {
            return new Scores(count + 1, total.add(score), best.max(score));
        }

        BigDecimal average() {
            return count == 0 ? null : total.divide(BigDecimal.valueOf(count), 1, RoundingMode.HALF_UP);
        }
    }

    private record LessonScores(String title, Scores scores) {}

    private static final Scores EMPTY = new Scores(0, BigDecimal.ZERO, BigDecimal.ZERO);
    private static final Comparator<Map.Entry<String, Scores>> GROUP_ORDER =
            Comparator.<Map.Entry<String, Scores>>comparingLong(entry -> entry.getValue().count()).reversed()
                    .thenComparing(Map.Entry::getKey);

    private ExerciseStatistics() {}

    static Statistics calculate(List<Attempt> newestFirst, int maximum) {
        Scores all = EMPTY;
        Map<UUID, LessonScores> lessons = new HashMap<>();
        Map<String, Scores> topics = new HashMap<>();
        Map<String, Scores> levels = new HashMap<>();
        for (Attempt attempt : newestFirst) {
            BigDecimal score = ExerciseService.score(attempt.correctCount(), attempt.totalQuestions());
            all = all.add(score);
            lessons.compute(attempt.lessonId(), (id, group) -> group == null
                    ? new LessonScores(attempt.lessonTitle(), EMPTY.add(score))
                    : new LessonScores(group.title(), group.scores().add(score)));
            add(topics, attempt.lessonTopic(), score);
            add(levels, attempt.lessonLevel(), score);
        }

        List<TrendPoint> trend = newestFirst.subList(0, Math.min(20, newestFirst.size())).reversed().stream()
                .map(a -> new TrendPoint(a.id(), a.lessonId(), a.lessonTitle(),
                        ExerciseService.score(a.correctCount(), a.totalQuestions()), a.submittedAt())).toList();
        var best = lessons.entrySet().stream().map(entry -> new LessonBest(entry.getKey(), entry.getValue().title(),
                        entry.getValue().scores().best(), entry.getValue().scores().count()))
                .sorted(Comparator.comparing(LessonBest::bestScorePercent).reversed()
                        .thenComparing(group -> group.lessonId().toString()))
                .limit(10).toList();
        var byTopic = topics.entrySet().stream().sorted(GROUP_ORDER)
                .map(e -> new TopicStats(e.getKey(), e.getValue().count(), e.getValue().average())).toList();
        var byLevel = levels.entrySet().stream().sorted(GROUP_ORDER)
                .map(e -> new LevelStats(e.getKey(), e.getValue().count(), e.getValue().average())).toList();
        return new Statistics(new Scope(true, maximum), all.count(), lessons.size(), all.average(), trend, best,
                byTopic, byLevel);
    }

    private static void add(Map<String, Scores> groups, String key, BigDecimal score) {
        groups.compute(key == null ? "UNSPECIFIED" : key,
                (name, scores) -> (scores == null ? EMPTY : scores).add(score));
    }
}
