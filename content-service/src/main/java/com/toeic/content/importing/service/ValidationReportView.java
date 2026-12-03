package com.toeic.content.importing.service;

import java.util.List;
import java.util.Map;

public record ValidationReportView(
        Integer schemaVersion,
        SourceInfo source,
        Counts counts,
        List<Item> items,
        List<QuarantinedItem> quarantined,
        boolean truncated
) {
    public ValidationReportView {
        items = items == null ? List.of() : List.copyOf(items);
        quarantined = quarantined == null ? List.of() : List.copyOf(quarantined);
    }

    public record SourceInfo(
            String sourceId,
            String name,
            String revision,
            boolean approved
    ) {}

    public record Counts(
            int quizzes,
            int questions,
            int groups,
            int warnings,
            int errors,
            int missingExplanation,
            Map<String, Integer> byPart
    ) {
        public Counts {
            byPart = byPart == null ? Map.of() : Map.copyOf(byPart);
        }
    }

    public record Item(
            String sourceItemId,
            String severity,
            String code,
            String field
    ) {}

    public record QuarantinedItem(
            String sourceItemId,
            String reason
    ) {}
}
