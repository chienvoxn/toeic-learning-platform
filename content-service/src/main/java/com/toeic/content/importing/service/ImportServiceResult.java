package com.toeic.content.importing.service;

import java.util.UUID;

public final class ImportServiceResult {
    private ImportServiceResult() {}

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
        IMPORT_STAGING_MISSING,
        IMPORT_STAGING_FAILED,
        INVALID_PARAMETER
    }

    public sealed interface CreateAndValidateResult
            permits CreateAndValidateResult.Success, CreateAndValidateResult.Failure {
        record Success(ImportJobView job) implements CreateAndValidateResult {}
        record Failure(ImportFailureCode code, UUID importId) implements CreateAndValidateResult {}
    }

    public sealed interface GetJobResult
            permits GetJobResult.Found, GetJobResult.Failure {
        record Found(ImportJobView job, ValidationReportView report) implements GetJobResult {}
        record Failure(ImportFailureCode code) implements GetJobResult {}
    }

    public sealed interface GetOwnerPreviewResult
            permits GetOwnerPreviewResult.Found, GetOwnerPreviewResult.Failure {
        record Found(OwnerPreviewView preview) implements GetOwnerPreviewResult {}
        record Failure(ImportFailureCode code) implements GetOwnerPreviewResult {}
    }
}
