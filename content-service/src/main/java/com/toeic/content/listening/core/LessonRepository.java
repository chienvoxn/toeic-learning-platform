package com.toeic.content.listening.core;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LessonRepository {
    record LinkedQuiz(UUID quizId, String title, int part) {}
    record CatalogFilter(String topic, String level, Lesson.SourceType source, String query) {}
    record CatalogEntry(UUID id, Lesson.Metadata metadata, Lesson.SourceType source, Instant publishedAt,
                        boolean hasTranscript, boolean hasLinkedQuiz, boolean hasExercises) {}
    record AdminFilter(String scope, LessonAccessPort.LessonPlaybackState status, UUID ownerId, String query) {}
    record AdminEntry(Lesson lesson, Long sizeBytes) {}

    void lockOwner(UUID owner);
    Optional<Lesson> findOwned(UUID owner, UUID id, boolean lock);
    Optional<Lesson> findReadable(UUID actor, UUID id);
    long count(UUID owner, String scope, LessonAccessPort.LessonPlaybackState status);
    long countActiveCatalog(UUID owner);
    List<Lesson> mine(UUID owner, String scope, LessonAccessPort.LessonPlaybackState status, long offset, int size);
    List<CatalogEntry> catalog(CatalogFilter filter, long offset, int size);
    long countCatalog(CatalogFilter filter);
    List<AdminEntry> adminLessons(AdminFilter filter, long offset, int size);
    long countAdminLessons(AdminFilter filter);
    Optional<Lesson> findById(UUID id, boolean lock);
    boolean takedown(UUID id, long expectedVersion, Instant now);
    boolean restoreFromTakedown(UUID id, long expectedVersion, Instant now);
    Optional<LinkedQuiz> linkedQuiz(UUID owner, UUID quiz, boolean lock);
    List<Lesson> summaries(UUID owner, List<UUID> ids);
    void insert(Lesson lesson);
    void update(Lesson lesson);
    void delete(UUID id, Instant now);
    int segmentCount(UUID id);
    List<Lesson.Segment> transcript(UUID id);
    void replaceTranscript(UUID id, List<Lesson.Segment> segments);
    int exerciseQuestionCount(UUID id);
    List<ExerciseQuestion> exerciseQuestions(UUID id);
    void replaceExerciseQuestions(UUID id, List<ExerciseQuestion> questions);
    void updateExerciseVersion(UUID id, long version, Instant now);
}
