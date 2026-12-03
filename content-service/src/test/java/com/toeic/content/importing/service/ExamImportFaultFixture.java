package com.toeic.content.importing.service;

import java.util.function.Consumer;

public final class ExamImportFaultFixture {
    private ExamImportFaultFixture() {}

    public static AutoCloseable install(ExamImportService service, Consumer<String> hook) {
        service.setFaultHook(hook::accept);
        return () -> service.setFaultHook(null);
    }
}
