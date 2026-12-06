package com.toeic.content.provenance.core;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public class SourceApprovalRegistry {
    private final List<SourceApprovalEntry> entries;
    private final Map<SourceKey, SourceApprovalEntry> index;

    public SourceApprovalRegistry(List<SourceApprovalEntry> entries) {
        this.entries = List.copyOf(entries);
        this.index = this.entries.stream()
                .collect(Collectors.toUnmodifiableMap(
                        e -> new SourceKey(e.sourceId(), e.revision()),
                        Function.identity()
                ));
    }

    public static SourceApprovalRegistry empty() {
        return new SourceApprovalRegistry(List.of());
    }

    public List<SourceApprovalEntry> entries() {
        return entries;
    }

    public Optional<SourceApprovalEntry> find(String sourceId, String revision) {
        if (sourceId == null || revision == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(index.get(new SourceKey(sourceId, revision)));
    }

    public Optional<SourceApprovalEntry> findByCompositeSourceId(String sourceId) {
        int separator = sourceId == null ? -1 : sourceId.indexOf('@');
        if (separator < 0) {
            return Optional.empty();
        }
        return find(sourceId.substring(0, separator), sourceId.substring(separator + 1));
    }

    private record SourceKey(String sourceId, String revision) {}
}
