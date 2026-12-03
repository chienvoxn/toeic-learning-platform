package com.toeic.content.importing.service;

import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.core.ImportKind;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

public record ImportJobView(
        UUID importId,
        ImportKind kind,
        ImportJobState state,
        OffsetDateTime createdAt,
        OffsetDateTime expiresAt,
        boolean duplicate,
        String packageSha256Prefix,
        Summary summary
) {
    public record Summary(
            Map<Integer, Integer> countsByPart,
            int warnings,
            int errors
    ) {
        public Summary {
            countsByPart = countsByPart == null ? Map.of() : Map.copyOf(countsByPart);
        }
    }
}
