package com.toeic.content.media.core;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

public interface QuizMediaRegistryPort {

    record QuestionLinkTarget(UUID quizId, UUID questionId, QuizMediaKind role) {}

    record ActiveLinkKey(UUID mediaId, UUID quizId, UUID questionId, QuizMediaKind role) {}

    record LegacyMediaUpsert(
            String fileName,
            QuizMediaKind kind,
            String declaredMime,
            String verifiedMime,
            String sha256,
            Long sizeBytes,
            QuizMediaStatus status,
            OffsetDateTime verifiedAt
    ) {}

    record LegacyMediaUpsertOutcome(QuizMediaRecord record, int linksCreated) {}

    /** Read-only scan of legacy audio_url and image_url columns in toeic_questions. */
    List<QuestionMediaReference> findAllQuestionMediaReferences();

    Map<String, QuizMediaRecord> findAllQuizMediaByFileName();

    Optional<QuizMediaRecord> findByFileName(String fileName);

    Set<ActiveLinkKey> findAllActiveLinkKeys();

    List<QuizMediaLinkRecord> findActiveLinksByMediaId(UUID mediaId);

    /**
     * Atomically upserts a {@code legacy = true} row in {@code quiz_media} (always keeping
     * {@code uploader_user_id = NULL}) and optionally ensures all provided active links in one transaction.
     * Never modifies existing {@code legacy = false} rows.
     */
    Optional<LegacyMediaUpsertOutcome> upsertLegacyMediaAndLinks(
            LegacyMediaUpsert upsert,
            List<QuestionLinkTarget> linksToEnsure
    );

    /**
     * Runs {@code action} under a non-blocking replica advisory lock scoped to the active database schema.
     * Returns {@link Optional#empty()} immediately if another replica already holds the lock.
     */
    <T> Optional<T> runWithReplicaLock(Supplier<T> action);
}
