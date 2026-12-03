package com.toeic.content.importing.examschema;

import java.util.List;

public record ExamValidationReport(
        boolean valid,
        Integer schemaVersion,
        String packageId,
        ExamSourceDeclaration source,
        ExamValidationStats stats,
        List<ExamValidationIssue> issues,
        boolean truncated,
        int totalErrorCount,
        int totalWarningCount
) {
    public ExamValidationReport {
        issues = issues == null ? List.of() : List.copyOf(issues);
        stats = stats == null ? ExamValidationStats.empty() : stats;
    }
}
