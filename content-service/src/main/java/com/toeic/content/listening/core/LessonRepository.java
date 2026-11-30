package com.toeic.content.listening.core;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LessonRepository {
    void lockOwner(UUID owner);
    Optional<Lesson> findOwnedPrivate(UUID owner, UUID id, boolean lock);
    long count(UUID owner, LessonAccessPort.LessonPlaybackState status);
    List<Lesson> mine(UUID owner, LessonAccessPort.LessonPlaybackState status, long offset, int size);
    List<Lesson> summaries(UUID owner, List<UUID> ids);
    void insert(Lesson lesson);
    void update(Lesson lesson);
    void delete(UUID id, Instant now);
    int segmentCount(UUID id);
    List<Lesson.Segment> transcript(UUID id);
    void replaceTranscript(UUID id, List<Lesson.Segment> segments);
}
