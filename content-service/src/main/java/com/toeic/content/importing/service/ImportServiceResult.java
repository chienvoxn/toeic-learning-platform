package com.toeic.content.importing.service;

import java.util.UUID;
import java.util.List;
import com.toeic.content.importing.core.ImportJobState;

public final class ImportServiceResult {
    private ImportServiceResult() {}

    public record ResultRef(int position, String kind, UUID id, String title, String status, String outputState) {}

    public sealed interface CommitResult {
        record Committed(UUID importId, List<ResultRef> resultRefs) implements CommitResult {}
        record AlreadyCommitted(UUID importId, List<ResultRef> resultRefs) implements CommitResult {}
        record Failure(ImportFailureCode code, ImportJobState state) implements CommitResult {}
    }

    public enum ImportFailureCode {
        IMPORT_ACTIVE_LIMIT,
        IMPORT_BUSY,
        IMPORT_PACKAGE_TOO_LARGE,
        IMPORT_NOT_A_PACKAGE,
        IMPORT_ARCHIVE_UNSAFE,
        INSUFFICIENT_STORAGE,
        IMPORT_NOT_FOUND,
        IMPORT_STATE_INVALID,
        IMPORT_EXPIRED,
        IMPORT_IN_PROGRESS,
        DEPENDENCY_UNAVAILABLE,
        IMPORT_COMMIT_FAILED,
        IMPORT_CHECKSUM_MISMATCH,
        SOURCE_MISMATCH,
        IMPORT_STAGING_MISSING,
        IMPORT_STAGING_FAILED,
        INVALID_PARAMETER
    }

    public sealed interface CreateAndValidateResult
            permits CreateAndValidateResult.Success, CreateAndValidateResult.Failure,
                    CreateAndValidateResult.AlreadyCommitted {
        record Success(ImportJobView job) implements CreateAndValidateResult {}
        record Failure(ImportFailureCode code, UUID importId) implements CreateAndValidateResult {}
        record AlreadyCommitted(UUID importId, List<ResultRef> resultRefs) implements CreateAndValidateResult {}
    }

    public sealed interface GetJobResult
            permits GetJobResult.Found, GetJobResult.Failure {
        record Found(ImportJobView job, ValidationReportView report, List<ResultRef> resultRefs) implements GetJobResult {}
        record Failure(ImportFailureCode code) implements GetJobResult {}
    }

    public sealed interface GetOwnerPreviewResult
            permits GetOwnerPreviewResult.Found, GetOwnerPreviewResult.Failure {
        record Found(OwnerPreviewView preview) implements GetOwnerPreviewResult {}
        record Failure(ImportFailureCode code) implements GetOwnerPreviewResult {}
    }
}
