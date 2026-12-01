package com.toeic.content.listening.core;

import static com.toeic.content.listening.core.Lesson.CATALOG;
import static com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState.DRAFT;
import static com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState.PUBLISHED;
import static com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState.TAKEN_DOWN;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionOperations;

public final class ExerciseService {
    private final LessonRepository lessons;
    private final TransactionOperations writes;
    private final TransactionOperations reads;
    private final Clock clock;

    public ExerciseService(LessonRepository lessons, TransactionOperations writes, TransactionOperations reads,
                           Clock clock) {
        this.lessons = lessons;
        this.writes = writes;
        this.reads = reads;
        this.clock = clock;
    }

    public record Exercises(long version, List<ExerciseQuestion> questions) {}
    public record Replacement(long version, Supplier<List<ExerciseQuestion>> questions) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Snapshot(boolean accessible, Long lessonVersion, String title, String topic, String level,
                           List<ExerciseQuestion> questions) {
        private static Snapshot unavailable() {
            return new Snapshot(false, null, null, null, null, null);
        }
    }

    public Exercises get(UUID owner, UUID id, boolean canWrite) {
        return reads.execute(tx -> {
            Lesson lesson = owned(owner, id, false);
            if (lesson.status() == TAKEN_DOWN) {
                throw LessonService.notFound();
            }
            requirePermission(canWrite);
            requireCatalog(lesson);
            return new Exercises(lesson.version(), lessons.exerciseQuestions(id));
        });
    }

    public Exercises replace(UUID owner, UUID id, boolean canWrite, Supplier<Replacement> request) {
        return writes.execute(tx -> {
            Lesson lesson = owned(owner, id, true);
            requirePermission(canWrite);
            Replacement replacement = request.get();
            requireCatalog(lesson);
            if (lesson.status() != DRAFT && lesson.status() != PUBLISHED) {
                throw LessonService.invalidState();
            }
            LessonService.requireVersion(lesson, replacement.version());
            List<ExerciseQuestion> questions = replacement.questions().get().stream()
                    .sorted(Comparator.comparingInt(ExerciseQuestion::position)).toList();
            if (questions.size() > ExerciseQuestion.MAX_QUESTIONS) {
                throw LessonService.invalid("questions");
            }
            for (int index = 0; index < questions.size(); index++) {
                if (questions.get(index).position() != index + 1) {
                    throw LessonService.invalid("position");
                }
            }
            lessons.replaceExerciseQuestions(id, questions);
            long version = lesson.version() + 1;
            lessons.updateExerciseVersion(id, version, clock.instant());
            return new Exercises(version, questions);
        });
    }

    public Snapshot snapshot(UUID id) {
        return reads.execute(tx -> {
            Lesson lesson = lessons.findById(id, false).orElse(null);
            if (lesson == null || lesson.status() != PUBLISHED || !CATALOG.equals(lesson.scope())) {
                return Snapshot.unavailable();
            }
            List<ExerciseQuestion> questions = lessons.exerciseQuestions(id);
            if (questions.isEmpty()) {
                return Snapshot.unavailable();
            }
            Lesson.Metadata metadata = lesson.metadata();
            return new Snapshot(true, lesson.version(), metadata.title(), metadata.topic(), metadata.level(), questions);
        });
    }

    private Lesson owned(UUID owner, UUID id, boolean lock) {
        return lessons.findOwned(owner, id, lock).orElseThrow(LessonService::notFound);
    }

    private static void requireCatalog(Lesson lesson) {
        if (!CATALOG.equals(lesson.scope())) {
            throw LessonService.invalid("scope");
        }
    }

    private static void requirePermission(boolean canWrite) {
        if (!canWrite) {
            throw new ListeningException(403, "FORBIDDEN", "Missing permission to modify Listening exercises");
        }
    }
}
