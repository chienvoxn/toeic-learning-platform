package com.toeic.content.importing.core;

import java.io.IOException;

public final class ImportPackageException extends IOException {
    private final ImportErrorCode code;

    public ImportPackageException(ImportErrorCode code) {
        this(code, code.message());
    }

    ImportPackageException(ImportErrorCode code, String safeMessage) {
        super(safeMessage);
        this.code = code;
    }

    public ImportErrorCode code() {
        return code;
    }
}
