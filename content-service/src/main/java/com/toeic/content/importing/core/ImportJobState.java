package com.toeic.content.importing.core;

public enum ImportJobState {
    UPLOADING,
    UPLOADED,
    DUPLICATE,
    FAILED,
    VALIDATING,
    VALIDATED,
    REJECTED,
    EXPIRED,
    COMMITTING,
    COMMITTED,
    FAILED_COMMIT,
    CANCELLED
}
