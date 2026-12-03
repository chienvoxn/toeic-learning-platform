package com.toeic.content.importing.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record OwnerPreviewView(
        UUID importId,
        String quizKey,
        int page,
        int pageSize,
        int totalItems,
        int totalPages,
        List<PreviewQuestion> items,
        boolean noCache
) {
    public OwnerPreviewView {
        items = items == null ? List.of() : List.copyOf(items);
        noCache = true;
    }

    public record PreviewQuestion(
            String sourceItemId,
            String quizKey,
            int part,
            int position,
            String groupKey,
            String prompt,
            Map<String, String> options,
            String correct,
            String passage,
            Map<String, String> explanation
    ) {
        public PreviewQuestion {
            options = options == null ? Map.of() : Map.copyOf(options);
            explanation = explanation == null ? Map.of() : Map.copyOf(explanation);
        }
    }
}
