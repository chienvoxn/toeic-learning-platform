package com.toeic.content.listening.core;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ModerationRepository {
    enum Action {
        TAKEDOWN, RESTORE, QUOTA_SET
    }

    enum ReasonCode {
        COPYRIGHT, ABUSE, ILLEGAL, OTHER
    }

    record Entry(UUID logId, UUID actorUserId, UUID lessonId, UUID targetUserId,
                 Action action, ReasonCode reasonCode, String note, Instant createdAt) {}

    void insert(Entry entry);

    List<Entry> findByLessonId(UUID lessonId);

    List<Entry> findByTargetUserId(UUID targetUserId);
}
