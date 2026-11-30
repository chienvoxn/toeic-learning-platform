package com.toeic.content.listening.adapters;

import com.toeic.content.listening.core.LessonAccessPort;
import java.util.Optional;
import java.util.UUID;

public final class NoLessonAccessPort implements LessonAccessPort {
    @Override
    public Optional<AttachedLesson> findLiveLessonByMedia(UUID mediaId) {
        return Optional.empty();
    }

    @Override
    public LessonPlaybackState lessonState(UUID lessonId) {
        return LessonPlaybackState.NOT_FOUND;
    }
}
