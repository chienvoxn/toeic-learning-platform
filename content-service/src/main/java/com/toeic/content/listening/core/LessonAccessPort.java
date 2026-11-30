package com.toeic.content.listening.core;

import java.util.Optional;
import java.util.UUID;

public interface LessonAccessPort {
    record AttachedLesson(UUID lessonId) {}
    enum LessonPlaybackState { DRAFT, PUBLISHED, ARCHIVED, TAKEN_DOWN, DELETED, NOT_FOUND }

    Optional<AttachedLesson> findLiveLessonByMedia(UUID mediaId);
    LessonPlaybackState lessonState(UUID lessonId);
}
