package com.toeic.content.importing.service;

import com.toeic.content.importing.adapters.StagingStore;
import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.core.ImportPackageException;
import com.toeic.content.importing.core.ImportStateMachine;
import com.toeic.content.importing.data.JdbcImportJobRepository;
import com.toeic.content.importing.data.JdbcImportJobRepository.TransitionResult;
import com.toeic.content.importing.service.ImportServiceResult.ImportFailureCode;
import java.nio.file.Path;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ExamImportCancellation {
    private static final Logger log = LoggerFactory.getLogger(ExamImportCancellation.class);

    private final JdbcImportJobRepository jobs;
    private final String stagingDir;

    public ExamImportCancellation(JdbcImportJobRepository jobs, String stagingDir) {
        this.jobs = jobs;
        this.stagingDir = stagingDir;
    }

    public sealed interface Result {
        record Cancelled() implements Result {}
        record Failure(ImportFailureCode code, ImportJobState state) implements Result {}
    }

    public boolean isOwned(UUID ownerUserId, UUID importId) {
        return jobs.findOwnedExam(ownerUserId, importId).isPresent();
    }

    public Result cancel(UUID ownerUserId, UUID importId) {
        while (true) {
            var job = jobs.findOwnedExam(ownerUserId, importId).orElse(null);
            if (job == null) {
                return new Result.Failure(ImportFailureCode.IMPORT_NOT_FOUND, null);
            }
            var state = job.state();
            if (state == ImportJobState.COMMITTING) {
                return new Result.Failure(ImportFailureCode.IMPORT_IN_PROGRESS, state);
            }
            if (state != ImportJobState.CANCELLED) {
                if (!ImportStateMachine.isValidTransition(state, ImportJobState.CANCELLED)) {
                    return new Result.Failure(ImportFailureCode.IMPORT_STATE_INVALID, state);
                }
                var transition = jobs.transition(importId, state, ImportJobState.CANCELLED, job.version());
                if (transition instanceof TransitionResult.Conflict) {
                    continue;
                }
                if (!(transition instanceof TransitionResult.Transitioned)) {
                    return new Result.Failure(ImportFailureCode.IMPORT_STATE_INVALID, state);
                }
            }
            // The CAS has committed before touching the filesystem. Repeated DELETE can retry cleanup.
            try {
                if (stagingDir != null && !stagingDir.isBlank()) {
                    StagingStore.delete(Path.of(stagingDir), importId);
                }
            } catch (ImportPackageException | RuntimeException ex) {
                log.warn("Could not clean staging for cancelled exam import {}", importId);
            }
            return new Result.Cancelled();
        }
    }
}
