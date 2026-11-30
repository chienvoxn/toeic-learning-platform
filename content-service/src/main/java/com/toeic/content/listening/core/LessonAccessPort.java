package com.toeic.content.listening.core;

import java.util.Optional;
import java.util.UUID;

public interface LessonAccessPort {
    record AttachedLesson(UUID lessonId) {}
    record LessonBinding(UUID mediaId, UUID owner, String scope, LessonPlaybackState status) {}
    enum LessonPlaybackState { DRAFT, PUBLISHED, ARCHIVED, TAKEN_DOWN, DELETED }

    Optional<AttachedLesson> findLiveLessonByMedia(UUID mediaId);
    Optional<LessonBinding> playbackBinding(UUID lessonId);
}
