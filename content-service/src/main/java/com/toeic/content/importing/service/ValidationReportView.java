package com.toeic.content.importing.service;

import java.util.List;
import java.util.Map;

public record ValidationReportView(
        Integer schemaVersion,
        SourceInfo source,
        Counts counts,
        List<Item> items,
        List<QuarantinedItem> quarantined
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
            int totalQuizzes,
            int totalQuestions,
            int totalPassages,
            Map<Integer, Integer> countsByPart,
            int errors,
            int warnings,
            boolean truncated
    ) {
        public Counts {
            countsByPart = countsByPart == null ? Map.of() : Map.copyOf(countsByPart);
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
