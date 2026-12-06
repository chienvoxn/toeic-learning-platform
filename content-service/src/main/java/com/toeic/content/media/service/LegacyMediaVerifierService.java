package com.toeic.content.media.service;

import com.toeic.content.media.core.LegacyMediaReferenceParser;
import com.toeic.content.media.core.LegacyMediaReferenceParser.ParsedReference;
import com.toeic.content.media.core.LegacyVerificationResult;
import com.toeic.content.media.core.LegacyVerificationResult.Transition;
import com.toeic.content.media.core.MediaValidators;
import com.toeic.content.media.core.QuestionMediaReference;
import com.toeic.content.media.core.QuizMediaKind;
import com.toeic.content.media.core.QuizMediaRecord;
import com.toeic.content.media.core.QuizMediaRegistryPort;
import com.toeic.content.media.core.QuizMediaRegistryPort.ActiveLinkKey;
import com.toeic.content.media.core.QuizMediaRegistryPort.LegacyMediaUpsert;
import com.toeic.content.media.core.QuizMediaRegistryPort.LegacyMediaUpsertOutcome;
import com.toeic.content.media.core.QuizMediaRegistryPort.LinkSyncOutcome;
import com.toeic.content.media.core.QuizMediaRegistryPort.QuestionLinkTarget;
import com.toeic.content.media.core.QuizMediaStatus;
import com.toeic.content.media.service.LegacyMediaInspector.DiskScan;
import com.toeic.content.media.service.LegacyMediaInspector.Outcome;
import com.toeic.content.media.service.LegacyMediaInspector.ReferencedInspection;
import com.toeic.content.media.service.LegacyMediaInspector.UnreferencedInspection;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * M1 startup-safe, bounded, idempotent, replica-locked legacy media verifier.
 *
 * <p>Invariants:
 * <ul>
 *   <li>Never deletes or modifies any file on disk.</li>
 *   <li>Never modifies {@code toeic_questions.audio_url} or {@code image_url}.</li>
 *   <li>Never assigns {@code uploader_user_id} for legacy files (always {@code NULL}).</li>
 *   <li>Never overwrites or quarantines non-legacy ({@code legacy = false}) registry rows.</li>
 *   <li>Never creates links for quarantined, missing, invalid, external, or unsafe references.</li>
 *   <li>Creates one active link per referencing (quiz_id, question_id, role) for READY files.</li>
 *   <li>Quarantined legacy files remain QUARANTINED while invalid; if repaired to valid and
 *       referenced, they are promoted to READY with an explicit audit transition and counter.</li>
 * </ul>
 */
public class LegacyMediaVerifierService {
    private static final Logger log = LoggerFactory.getLogger(LegacyMediaVerifierService.class);

    public static final int DEFAULT_MAX_ITEMS_PER_RUN = 200;
    public static final Duration DEFAULT_MAX_DURATION = Duration.ofSeconds(30);

    private final QuizMediaRegistryPort repository;
    private final Path mediaStorageDir;
    private final MediaValidators.Limits validatorLimits;
    private final int maxItemsPerRun;
    private final Duration maxDuration;
    private final Clock clock;
    private volatile String quarantinedRecheckCursor;

    public LegacyMediaVerifierService(
            QuizMediaRegistryPort repository,
            Path mediaStorageDir,
            MediaValidators.Limits validatorLimits,
            int maxItemsPerRun,
            Duration maxDuration,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.mediaStorageDir = mediaStorageDir == null ? null : mediaStorageDir.toAbsolutePath().normalize();
        this.validatorLimits = Objects.requireNonNull(validatorLimits, "validatorLimits");
        if (maxItemsPerRun <= 0) {
            throw new IllegalArgumentException("maxItemsPerRun must be > 0");
        }
        if (maxDuration == null || maxDuration.isNegative() || maxDuration.isZero()) {
            throw new IllegalArgumentException("maxDuration must be > 0");
        }
        this.maxItemsPerRun = maxItemsPerRun;
        this.maxDuration = maxDuration;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public LegacyVerificationResult verify() {
        Optional<LegacyVerificationResult> lockedResult = repository.runWithReplicaLock(this::verifyUnderLock);
        if (lockedResult.isEmpty()) {
            log.info("Legacy media M1 verifier skipped: another replica currently holds the verification lock");
            return LegacyVerificationResult.skippedLocked();
        }
        return lockedResult.get();
    }

    private LegacyVerificationResult verifyUnderLock() {
        Instant startedAt = clock.instant();
        Instant deadline = startedAt.plus(maxDuration);

        List<QuestionMediaReference> allRefs = repository.findAllQuestionMediaReferences();
        Map<String, QuizMediaRecord> existingByFile = repository.findAllQuizMediaByFileName();
        Set<ActiveLinkKey> existingActiveLinks = repository.findAllActiveLinkKeys();
        DiskScan diskScan = LegacyMediaInspector.scanFlatDirectory(mediaStorageDir);

        Map<String, List<QuestionMediaReference>> refsByFile = new TreeMap<>();
        int externalUrlCount = 0;
        int unsafeReferenceCount = 0;

        for (QuestionMediaReference ref : allRefs) {
            ParsedReference parsed = LegacyMediaReferenceParser.classify(ref.rawUrl());
            switch (parsed.type()) {
                case EMPTY -> {
                    // ignore
                }
                case EXTERNAL_URL -> externalUrlCount++;
                case UNSAFE_REFERENCE -> unsafeReferenceCount++;
                case INTERNAL_FILE -> refsByFile
                        .computeIfAbsent(parsed.fileName(), k -> new ArrayList<>())
                        .add(ref);
            }
        }

        // Partition work into prioritized deterministic queues so restarts always make forward progress:
        // Priority 1a: Unprocessed referenced files (new legacy files)
        // Priority 1b: Existing READY legacy files whose active links drifted (no file re-hash needed)
        // Priority 2: Unprocessed unreferenced files on disk
        // Priority 3: Existing QUARANTINED legacy files (re-checked for repair when budget remains)
        List<String> priority1NewReferenced = new ArrayList<>();
        List<String> priority1LinkSync = new ArrayList<>();
        Map<String, List<QuestionMediaReference>> matchingRefsForLinkSync = new java.util.HashMap<>();
        List<String> priority2Unreferenced = new ArrayList<>();
        List<String> priority3QuarantinedRecheck = new ArrayList<>();

        Map<java.util.UUID, Set<QuestionLinkTarget>> activeSlotsByMediaId = new java.util.HashMap<>();
        for (ActiveLinkKey key : existingActiveLinks) {
            activeSlotsByMediaId
                    .computeIfAbsent(key.mediaId(), k -> new java.util.HashSet<>())
                    .add(new QuestionLinkTarget(key.quizId(), key.questionId(), key.role()));
        }

        int skippedNonLegacyCount = 0;
        int unchangedCount = 0;

        for (Map.Entry<String, List<QuestionMediaReference>> entry : refsByFile.entrySet()) {
            String fileName = entry.getKey();
            QuizMediaRecord existing = existingByFile.get(fileName);
            if (existing == null) {
                priority1NewReferenced.add(fileName);
            } else if (!existing.legacy()) {
                skippedNonLegacyCount++;
            } else if (existing.status() == QuizMediaStatus.READY) {
                // Never demote/re-inspect an already-READY legacy file on mismatched question roles;
                // sync only references whose role matches existing.kind() and count mismatched ones.
                List<QuestionMediaReference> matchingRefs = new ArrayList<>();
                int mismatchedCount = 0;
                for (QuestionMediaReference ref : entry.getValue()) {
                    if (ref.role() == existing.kind()) {
                        matchingRefs.add(ref);
                    } else {
                        mismatchedCount++;
                    }
                }
                if (mismatchedCount > 0) {
                    unsafeReferenceCount += mismatchedCount;
                    log.warn("Ignored {} mismatched-role reference(s) for READY legacy media {}",
                            mismatchedCount, fileName);
                }
                matchingRefsForLinkSync.put(fileName, matchingRefs);
                if (hasLinkDrift(existing, matchingRefs, activeSlotsByMediaId)) {
                    priority1LinkSync.add(fileName);
                } else {
                    unchangedCount++;
                }
            } else if (existing.status() == QuizMediaStatus.QUARANTINED) {
                priority3QuarantinedRecheck.add(fileName);
            } else {
                unchangedCount++;
            }
        }

        // Also retire stale active links of READY legacy files that no longer have ANY question reference
        // (keeps quiz_media row READY and file on disk intact for attempt snapshots per spec §4).
        for (QuizMediaRecord existing : existingByFile.values()) {
            if (!existing.legacy() || existing.status() != QuizMediaStatus.READY) {
                continue;
            }
            if (refsByFile.containsKey(existing.fileName())) {
                continue;
            }
            Set<QuestionLinkTarget> staleSlots = activeSlotsByMediaId.getOrDefault(existing.mediaId(), Set.of());
            if (!staleSlots.isEmpty()) {
                priority1LinkSync.add(existing.fileName());
            }
        }
        priority1LinkSync.sort(String::compareTo);

        for (String diskFile : diskScan.safeFileNames()) {
            if (refsByFile.containsKey(diskFile)) {
                continue;
            }
            QuizMediaRecord existing = existingByFile.get(diskFile);
            if (existing == null) {
                priority2Unreferenced.add(diskFile);
            } else if (!existing.legacy()) {
                skippedNonLegacyCount++;
            } else if (!priority1LinkSync.contains(diskFile)) {
                // Already tracked as QUARANTINED or READY without link drift
                unchangedCount++;
            }
        }

        int processedCount = 0;
        int markedReadyCount = 0;
        int linksCreatedCount = 0;
        int markedQuarantinedCount = 0;
        int promotedFromQuarantinedCount = 0;
        List<Transition> transitions = new ArrayList<>();

        int pendingPrimaryTotal = priority1NewReferenced.size() + priority1LinkSync.size() + priority2Unreferenced.size();
        int pendingPrimaryProcessed = 0;

        // Execute Priority 1a (unprocessed referenced files)
        for (String fileName : priority1NewReferenced) {
            if (budgetExhausted(processedCount, deadline)) {
                break;
            }
            processedCount++;
            pendingPrimaryProcessed++;

            QuizMediaRecord existing = existingByFile.get(fileName);
            List<QuestionMediaReference> refs = refsByFile.get(fileName);
            FileProcessOutcome outcome = processReferencedFile(fileName, refs, existing);
            linksCreatedCount += outcome.linksCreated();
            if (outcome.newStatus() == QuizMediaStatus.READY) {
                markedReadyCount++;
                transitions.add(new Transition(fileName, null, QuizMediaStatus.READY, outcome.detailCode()));
                // Keep in-memory active slot view fresh so stale slots retired by this upsert aren't re-synced needlessly
                if (outcome.mediaId() != null) {
                    updateInMemorySlots(activeSlotsByMediaId, outcome.mediaId(), toTargets(refs));
                }
            } else if (outcome.newStatus() == QuizMediaStatus.QUARANTINED) {
                markedQuarantinedCount++;
                transitions.add(new Transition(fileName, null, QuizMediaStatus.QUARANTINED, outcome.detailCode()));
            }
        }

        // Execute Priority 1b (link-only sync for existing READY legacy files — no re-hash)
        for (String fileName : priority1LinkSync) {
            if (budgetExhausted(processedCount, deadline)) {
                break;
            }
            QuizMediaRecord existing = existingByFile.get(fileName);
            List<QuestionMediaReference> refs = matchingRefsForLinkSync.getOrDefault(fileName, List.of());
            // Re-check against in-memory slots in case Priority 1a already retired the stale slot
            if (!hasLinkDrift(existing, refs, activeSlotsByMediaId)) {
                pendingPrimaryProcessed++;
                unchangedCount++;
                continue;
            }
            processedCount++;
            pendingPrimaryProcessed++;

            List<QuestionLinkTarget> targets = toTargets(refs);
            LinkSyncOutcome synced = repository.syncActiveLinksForLegacyReady(existing.mediaId(), targets);
            linksCreatedCount += synced.linksCreated();
            updateInMemorySlots(activeSlotsByMediaId, existing.mediaId(), targets);
        }

        // Execute Priority 2 (unreferenced disk files -> QUARANTINED)
        for (String diskFile : priority2Unreferenced) {
            if (budgetExhausted(processedCount, deadline)) {
                break;
            }
            processedCount++;
            pendingPrimaryProcessed++;

            UnreferencedInspection inspected = LegacyMediaInspector.inspectUnreferencedFile(
                    mediaStorageDir, diskFile, validatorLimits.maxBytes());
            LegacyMediaUpsert upsert = new LegacyMediaUpsert(
                    diskFile,
                    inspected.kind(),
                    inspected.declaredMime(),
                    null,
                    inspected.sha256(),
                    inspected.sizeBytes(),
                    QuizMediaStatus.QUARANTINED,
                    null);
            Optional<LegacyMediaUpsertOutcome> stored = repository.upsertLegacyMediaAndLinks(upsert, List.of());
            if (stored.isPresent()) {
                markedQuarantinedCount++;
                transitions.add(new Transition(diskFile, null, QuizMediaStatus.QUARANTINED, "UNREFERENCED"));
            } else {
                skippedNonLegacyCount++;
            }
        }

        // Execute Priority 3 (resumable full-cycle re-check of QUARANTINED referenced legacy files)
        String cursor = this.quarantinedRecheckCursor;
        List<String> remainingQuarantinedCycle = new ArrayList<>();
        for (String fileName : priority3QuarantinedRecheck) {
            if (cursor == null || fileName.compareTo(cursor) > 0) {
                remainingQuarantinedCycle.add(fileName);
            }
        }
        int remainingQuarantinedProcessed = 0;
        String lastRechecked = cursor;
        for (String fileName : remainingQuarantinedCycle) {
            if (budgetExhausted(processedCount, deadline)) {
                break;
            }
            processedCount++;
            remainingQuarantinedProcessed++;
            lastRechecked = fileName;

            QuizMediaRecord existing = existingByFile.get(fileName);
            List<QuestionMediaReference> refs = refsByFile.get(fileName);
            FileProcessOutcome outcome = processReferencedFile(fileName, refs, existing);
            linksCreatedCount += outcome.linksCreated();
            if (outcome.newStatus() == QuizMediaStatus.READY) {
                markedReadyCount++;
                promotedFromQuarantinedCount++;
                transitions.add(new Transition(fileName, QuizMediaStatus.QUARANTINED, QuizMediaStatus.READY, "REPAIRED_VERIFIED"));
            } else {
                unchangedCount++;
            }
        }

        int pendingPrimaryRemaining = Math.max(0, pendingPrimaryTotal - pendingPrimaryProcessed);
        int remainingQuarantinedUnvisited = Math.max(0, remainingQuarantinedCycle.size() - remainingQuarantinedProcessed);
        if (remainingQuarantinedUnvisited == 0) {
            // Full cycle over QUARANTINED referenced files completed; reset cursor for next cycle.
            this.quarantinedRecheckCursor = null;
        } else {
            this.quarantinedRecheckCursor = lastRechecked;
        }

        int pendingRemaining = pendingPrimaryRemaining + remainingQuarantinedUnvisited;
        boolean hasMore = pendingRemaining > 0;
        long durationMillis = Duration.between(startedAt, clock.instant()).toMillis();

        LegacyVerificationResult result = new LegacyVerificationResult(
                false,
                hasMore,
                processedCount,
                markedReadyCount,
                linksCreatedCount,
                markedQuarantinedCount,
                promotedFromQuarantinedCount,
                unchangedCount,
                externalUrlCount,
                unsafeReferenceCount,
                diskScan.unsafeDiskEntryCount(),
                skippedNonLegacyCount,
                pendingRemaining,
                durationMillis,
                transitions);

        log.info("Legacy media M1 verifier pass finished: processed={}, ready={}, linksCreated={}, quarantined={}, "
                        + "promotedFromQuarantined={}, unchanged={}, externalUrls={}, unsafeRefs={}, unsafeDiskEntries={}, "
                        + "skippedNonLegacy={}, pendingRemaining={}, hasMore={}, durationMs={}",
                result.processedCount(),
                result.markedReadyCount(),
                result.linksCreatedCount(),
                result.markedQuarantinedCount(),
                result.promotedFromQuarantinedCount(),
                result.unchangedCount(),
                result.externalUrlCount(),
                result.unsafeReferenceCount(),
                result.unsafeDiskEntryCount(),
                result.skippedNonLegacyCount(),
                result.pendingRemainingCount(),
                result.hasMore(),
                result.durationMillis());

        return result;
    }

    private boolean budgetExhausted(int processedCount, Instant deadline) {
        if (processedCount >= maxItemsPerRun) {
            return true;
        }
        return processedCount > 0 && !clock.instant().isBefore(deadline);
    }

    private static boolean hasLinkDrift(
            QuizMediaRecord existing,
            List<QuestionMediaReference> refs,
            Map<java.util.UUID, Set<QuestionLinkTarget>> activeSlotsByMediaId) {
        Set<QuestionLinkTarget> currentActive = activeSlotsByMediaId.getOrDefault(existing.mediaId(), Set.of());
        Set<QuestionLinkTarget> desired = new java.util.HashSet<>();
        for (QuestionMediaReference ref : refs) {
            desired.add(new QuestionLinkTarget(ref.quizId(), ref.questionId(), ref.role()));
        }
        return !currentActive.equals(desired);
    }

    private static List<QuestionLinkTarget> toTargets(List<QuestionMediaReference> refs) {
        Set<QuestionLinkTarget> targets = new LinkedHashSet<>();
        for (QuestionMediaReference ref : refs) {
            targets.add(new QuestionLinkTarget(ref.quizId(), ref.questionId(), ref.role()));
        }
        return new ArrayList<>(targets);
    }

    private static void updateInMemorySlots(
            Map<java.util.UUID, Set<QuestionLinkTarget>> activeSlotsByMediaId,
            java.util.UUID mediaId,
            List<QuestionLinkTarget> newTargets) {
        Set<QuestionLinkTarget> newSet = new java.util.HashSet<>(newTargets);
        for (Map.Entry<java.util.UUID, Set<QuestionLinkTarget>> entry : activeSlotsByMediaId.entrySet()) {
            if (!entry.getKey().equals(mediaId)) {
                entry.getValue().removeAll(newSet);
            }
        }
        activeSlotsByMediaId.put(mediaId, newSet);
    }

    private record FileProcessOutcome(java.util.UUID mediaId, QuizMediaStatus newStatus, int linksCreated, String detailCode) {}

    private FileProcessOutcome processReferencedFile(
            String fileName,
            List<QuestionMediaReference> refs,
            QuizMediaRecord existing) {
        Set<QuizMediaKind> roles = EnumSet.noneOf(QuizMediaKind.class);
        Set<QuestionLinkTarget> targets = new LinkedHashSet<>();
        for (QuestionMediaReference ref : refs) {
            roles.add(ref.role());
            targets.add(new QuestionLinkTarget(ref.quizId(), ref.questionId(), ref.role()));
        }

        ReferencedInspection inspected = LegacyMediaInspector.inspectReferencedFile(
                mediaStorageDir, fileName, roles, validatorLimits);

        if (inspected.outcome() == Outcome.VALID) {
            OffsetDateTime verifiedAt = existing != null
                    && existing.status() == QuizMediaStatus.READY
                    && Objects.equals(existing.sha256(), inspected.sha256())
                    && existing.verifiedAt() != null
                    ? existing.verifiedAt()
                    : OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

            LegacyMediaUpsert upsert = new LegacyMediaUpsert(
                    fileName,
                    inspected.kind(),
                    inspected.declaredMime(),
                    inspected.verifiedMime(),
                    inspected.sha256(),
                    inspected.sizeBytes(),
                    QuizMediaStatus.READY,
                    verifiedAt);

            Optional<LegacyMediaUpsertOutcome> stored = repository.upsertLegacyMediaAndLinks(
                    upsert, new ArrayList<>(targets));
            if (stored.isEmpty()) {
                return new FileProcessOutcome(null, null, 0, "SKIPPED_NON_LEGACY");
            }
            return new FileProcessOutcome(
                    stored.get().record().mediaId(), QuizMediaStatus.READY, stored.get().linksCreated(), inspected.detailCode());
        }

        // Invalid structure, conflicting roles, unsupported format, or missing on disk -> QUARANTINED (no links!)
        if (existing != null
                && existing.status() == QuizMediaStatus.QUARANTINED
                && Objects.equals(existing.kind(), inspected.kind())
                && Objects.equals(existing.declaredMime(), inspected.declaredMime())
                && Objects.equals(existing.sha256(), inspected.sha256())
                && Objects.equals(existing.sizeBytes(), inspected.sizeBytes())
                && existing.verifiedMime() == null
                && existing.verifiedAt() == null) {
            // Avoid unnecessary DB write when quarantined row metadata is already identical
            return new FileProcessOutcome(existing.mediaId(), QuizMediaStatus.QUARANTINED, 0, inspected.detailCode());
        }

        LegacyMediaUpsert upsert = new LegacyMediaUpsert(
                fileName,
                inspected.kind(),
                inspected.declaredMime(),
                null,
                inspected.sha256(),
                inspected.sizeBytes(),
                QuizMediaStatus.QUARANTINED,
                null);
        Optional<LegacyMediaUpsertOutcome> stored = repository.upsertLegacyMediaAndLinks(upsert, List.of());
        if (stored.isEmpty()) {
            return new FileProcessOutcome(null, null, 0, "SKIPPED_NON_LEGACY");
        }
        return new FileProcessOutcome(
                stored.get().record().mediaId(), QuizMediaStatus.QUARANTINED, 0, inspected.detailCode());
    }
}
