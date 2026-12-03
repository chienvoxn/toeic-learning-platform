package com.toeic.content.importing.core;

public enum ImportErrorCode {
    IMPORT_ARCHIVE_UNSAFE("The package archive is unsafe or malformed."),
    IMPORT_NOT_A_PACKAGE("The upload is not a ZIP package."),
    IMPORT_PACKAGE_TOO_LARGE("The upload exceeds the package size limit."),
    INSUFFICIENT_STORAGE("Insufficient staging storage."),
    IMPORT_INVALID_ID("Invalid import identifier."),
    IMPORT_STAGING_EXISTS("Staging already exists for this import."),
    IMPORT_STAGING_IO("The staging operation failed.");

    private final String message;

    ImportErrorCode(String message) {
        this.message = message;
    }

    public String message() {
        return message;
    }
}
