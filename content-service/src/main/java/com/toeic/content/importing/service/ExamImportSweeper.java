package com.toeic.content.importing.service;

import com.toeic.content.importing.adapters.StagingStore;
import com.toeic.content.importing.core.ImportPackageException;
import com.toeic.content.importing.data.JdbcImportJobRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ExamImportSweeper {
    private static final Logger log = LoggerFactory.getLogger(ExamImportSweeper.class);
    private static final int DEFAULT_BATCH_SIZE = 100;
    private static final int MAX_BATCHES_PER_RUN = 100;

    public record SweepResult(
            int takenOverCommits,
            int expiredJobs,
            int releasedSlots,
            int cleanedStagingDirs
    ) {}

    private final JdbcImportJobRepository repository;
    private final Path stagingRoot;
    private final int batchSize;

    public ExamImportSweeper(JdbcImportJobRepository repository, Path stagingRoot) {
        this(repository, stagingRoot, DEFAULT_BATCH_SIZE);
    }

    public ExamImportSweeper(JdbcImportJobRepository repository, Path stagingRoot, int batchSize) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.stagingRoot = stagingRoot == null ? null : stagingRoot.toAbsolutePath().normalize();
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize must be > 0");
        }
        this.batchSize = batchSize;
    }

    public SweepResult sweep() {
        int takenOverCommits = sweepExpiredLeases();
        int expiredJobs = sweepExpiredJobs();
        int releasedSlots = repository.releaseOrphanedSlots();
        int cleanedStagingDirs = cleanupTerminalStagingDirs();
        if (takenOverCommits > 0 || expiredJobs > 0 || releasedSlots > 0 || cleanedStagingDirs > 0) {
            log.info("Exam import sweep completed: takenOverCommits={}, expiredJobs={}, releasedSlots={}, cleanedStagingDirs={}",
                    takenOverCommits, expiredJobs, releasedSlots, cleanedStagingDirs);
        }
        return new SweepResult(takenOverCommits, expiredJobs, releasedSlots, cleanedStagingDirs);
    }

    private int sweepExpiredLeases() {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES_PER_RUN; i++) {
            int taken = repository.takeOverExpiredCommitsBatch(batchSize);
            total += taken;
            if (taken < batchSize) {
                break;
            }
        }
        return total;
    }

    private int sweepExpiredJobs() {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES_PER_RUN; i++) {
            List<UUID> expiredIds = repository.expireJobsBatch(batchSize);
            for (UUID id : expiredIds) {
                safeDeleteStaging(id);
            }
            total += expiredIds.size();
            if (expiredIds.size() < batchSize) {
                break;
            }
        }
        return total;
    }

    private int cleanupTerminalStagingDirs() {
        if (stagingRoot == null || !Files.isDirectory(stagingRoot, LinkOption.NOFOLLOW_LINKS)) {
            return 0;
        }
        List<UUID> candidateIds = new ArrayList<>();
        try (Stream<Path> entries = Files.list(stagingRoot)) {
            entries.forEach(entry -> {
                UUID id = parseUuidName(entry.getFileName().toString());
                if (id != null) {
                    candidateIds.add(id);
                }
            });
        } catch (IOException ex) {
            log.warn("Could not scan import staging directory for terminal cleanup: {}", ex.getMessage());
            return 0;
        }
        if (candidateIds.isEmpty()) {
            return 0;
        }
        int cleaned = 0;
        for (int i = 0; i < candidateIds.size(); i += batchSize) {
            List<UUID> batch = candidateIds.subList(i, Math.min(i + batchSize, candidateIds.size()));
            Set<UUID> terminalIds = repository.findTerminalJobIds(batch);
            for (UUID terminalId : terminalIds) {
                if (safeDeleteStaging(terminalId)) {
                    cleaned++;
                }
            }
        }
        return cleaned;
    }

    private boolean safeDeleteStaging(UUID importId) {
        if (stagingRoot == null || !Files.isDirectory(stagingRoot, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        Path jobDir = stagingRoot.resolve(importId.toString());
        if (!Files.exists(jobDir, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try {
            StagingStore.delete(stagingRoot, importId);
            return true;
        } catch (ImportPackageException | RuntimeException ex) {
            log.warn("Best-effort staging cleanup failed for import {}: {}", importId, ex.getMessage());
            return false;
        }
    }

    static UUID parseUuidName(String name) {
        if (name == null || name.length() != 36) {
            return null;
        }
        try {
            UUID id = UUID.fromString(name);
            return id.toString().equals(name) ? id : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
