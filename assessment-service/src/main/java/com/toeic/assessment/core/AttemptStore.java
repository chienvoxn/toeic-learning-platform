package com.toeic.assessment.core;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Application-facing persistence port for Attempt. */
public interface AttemptStore {
    void lockStart(UUID userId, UUID key);

    Optional<Attempt> findByUserIdAndIdempotencyKey(UUID userId, UUID key);

    Attempt save(Attempt attempt);
    Optional<Attempt> findById(UUID attemptId);
    Optional<Attempt> lockOwn(UUID attemptId, UUID userId);
    List<Attempt> findByUserIdOrderByCreatedAtDesc(UUID userId);
}
