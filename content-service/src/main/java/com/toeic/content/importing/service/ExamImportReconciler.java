package com.toeic.content.importing.service;

import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.data.JdbcImportJobRepository;
import com.toeic.content.importing.data.JdbcImportJobRepository.UnreferencedLedgerItem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

public class ExamImportReconciler {
    private static final Logger log = LoggerFactory.getLogger(ExamImportReconciler.class);
    private static final int DEFAULT_BATCH_SIZE = 100;
    private static final Set<ImportJobState> TERMINAL_STATES = EnumSet.of(
            ImportJobState.DUPLICATE,
            ImportJobState.FAILED,
            ImportJobState.REJECTED,
            ImportJobState.EXPIRED,
            ImportJobState.CANCELLED,
            ImportJobState.COMMITTED
    );

    public record OrphanStagingEntry(String entryName, UUID importId, String reason) {}

    public record ReconcileReport(
            Instant checkedAt,
            List<OrphanStagingEntry> orphanStaging,
            List<UUID> expiredLeaseCommitting,
            List<UUID> committedMissingOutputs,
            List<UnreferencedLedgerItem> unreferencedMovedMedia
    ) {
        public boolean isClean() {
            return orphanStaging.isEmpty()
                    && expiredLeaseCommitting.isEmpty()
                    && committedMissingOutputs.isEmpty()
                    && unreferencedMovedMedia.isEmpty();
        }
    }

    private final JdbcImportJobRepository repository;
    private final Path stagingRoot;
    private final Clock clock;
    private final int batchSize;

    public ExamImportReconciler(JdbcImportJobRepository repository, Path stagingRoot, Clock clock) {
        this(repository, stagingRoot, clock, DEFAULT_BATCH_SIZE);
    }

    public ExamImportReconciler(JdbcImportJobRepository repository, Path stagingRoot, Clock clock, int batchSize) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.stagingRoot = stagingRoot == null ? null : stagingRoot.toAbsolutePath().normalize();
        this.clock = Objects.requireNonNull(clock, "clock");
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize must be > 0");
        }
        this.batchSize = batchSize;
    }

    public ReconcileReport reconcile() {
        List<OrphanStagingEntry> orphanStaging = scanOrphanStaging();
        List<UUID> expiredLeaseCommitting = repository.findExpiredCommittingJobIds();
        List<UUID> committedMissingOutputs = repository.findCommittedJobsMissingOutputsOrProvenance();
        List<UnreferencedLedgerItem> unreferencedMovedMedia = repository.findUnreferencedMovedLedger();

        ReconcileReport report = new ReconcileReport(
                Instant.now(clock),
                List.copyOf(orphanStaging),
                List.copyOf(expiredLeaseCommitting),
                List.copyOf(committedMissingOutputs),
                List.copyOf(unreferencedMovedMedia)
        );
        if (report.isClean()) {
            log.info("Exam import reconcile report-only: clean (0 anomalies)");
        } else {
            log.info("Exam import reconcile report-only: orphanStaging={}, expiredLeaseCommitting={}, committedMissingOutputs={}, unreferencedMovedMedia={}",
                    orphanStaging.size(),
                    expiredLeaseCommitting.size(),
                    committedMissingOutputs.size(),
                    unreferencedMovedMedia.size());
        }
        return report;
    }

    private List<OrphanStagingEntry> scanOrphanStaging() {
        if (stagingRoot == null || !Files.isDirectory(stagingRoot, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        List<OrphanStagingEntry> anomalies = new ArrayList<>();
        List<UUID> validIds = new ArrayList<>();
        try (Stream<Path> entries = Files.list(stagingRoot)) {
            entries.forEach(entry -> {
                String name = entry.getFileName().toString();
                UUID id = ExamImportSweeper.parseUuidName(name);
                if (id == null) {
                    anomalies.add(new OrphanStagingEntry(name, null, "NON_JOB_ENTRY"));
                } else {
                    validIds.add(id);
                }
            });
        } catch (IOException ex) {
            log.warn("Could not scan import staging directory during reconcile: {}", ex.getMessage());
            return anomalies;
        }
        for (int i = 0; i < validIds.size(); i += batchSize) {
            int end = Math.min(i + batchSize, validIds.size());
            List<UUID> batch = validIds.subList(i, end);
            Map<UUID, ImportJobState> states;
            try {
                states = repository.findJobStatesByIds(batch);
            } catch (CannotCreateTransactionException | DataAccessResourceFailureException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                log.warn("Reconcile staging batch lookup failed for range [{}, {}): {}", i, end, ex.getMessage());
                anomalies.add(new OrphanStagingEntry("batch-" + i + "-" + end, null, "BATCH_LOOKUP_FAILED"));
                continue;
            }
            for (UUID id : batch) {
                ImportJobState state = states.get(id);
                if (state == null) {
                    anomalies.add(new OrphanStagingEntry(id.toString(), id, "MISSING_JOB"));
                } else if (TERMINAL_STATES.contains(state)) {
                    anomalies.add(new OrphanStagingEntry(id.toString(), id, "TERMINAL_JOB_" + state.name()));
                }
            }
        }
        return anomalies;
    }
}
