package com.toeic.interaction.listening.core;

import java.util.UUID;

public interface LessonAccessPort {
    void requireAccessible(UUID userId, UUID lessonId);
}
