package com.toeic.content.media.core;

import java.util.List;

/**
 * Result of M0 dry-run legacy media classification.
 * Never exposes sensitive host paths, file contents, or raw external URLs.
 */
public record LegacyMediaReport(
        int referencedValidCount,
        int referencedInvalidStructureCount,
        int referencedMissingOnDiskCount,
        int unreferencedOnDiskCount,
        int externalUrlCount,
        int unsafeReferenceCount,
        int unsafeDiskEntryCount,
        int alreadyManagedNonLegacyCount,
        List<Item> items
) {
    public enum Category {
        REFERENCED_VALID,
        REFERENCED_INVALID_STRUCTURE,
        REFERENCED_MISSING_ON_DISK,
        UNREFERENCED_ON_DISK,
        EXTERNAL_URL,
        UNSAFE_REFERENCE,
        UNSAFE_DISK_ENTRY
    }

    public record Item(
            Category category,
            String fileName,
            int referenceCount,
            String detailCode
    ) {}

    public LegacyMediaReport {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
