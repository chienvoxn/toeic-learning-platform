package com.toeic.content.media.service;

import com.toeic.content.media.core.LegacyMediaReferenceParser;
import com.toeic.content.media.core.LegacyMediaReferenceParser.ParsedReference;
import com.toeic.content.media.core.LegacyMediaReport;
import com.toeic.content.media.core.LegacyMediaReport.Category;
import com.toeic.content.media.core.LegacyMediaReport.Item;
import com.toeic.content.media.core.MediaValidators;
import com.toeic.content.media.core.QuestionMediaReference;
import com.toeic.content.media.core.QuizMediaKind;
import com.toeic.content.media.core.QuizMediaRecord;
import com.toeic.content.media.core.QuizMediaRegistryPort;
import com.toeic.content.media.service.LegacyMediaInspector.DiskScan;
import com.toeic.content.media.service.LegacyMediaInspector.ReferencedInspection;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * M0 dry-run legacy media classification service.
 * Strictly read-only: never modifies database rows or filesystem entries.
 */
public class LegacyMediaReportService {
    private static final Logger log = LoggerFactory.getLogger(LegacyMediaReportService.class);

    private final QuizMediaRegistryPort repository;
    private final Path mediaStorageDir;
    private final MediaValidators.Limits validatorLimits;

    public LegacyMediaReportService(
            QuizMediaRegistryPort repository,
            Path mediaStorageDir,
            MediaValidators.Limits validatorLimits) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.mediaStorageDir = mediaStorageDir == null ? null : mediaStorageDir.toAbsolutePath().normalize();
        this.validatorLimits = Objects.requireNonNull(validatorLimits, "validatorLimits");
    }

    public LegacyMediaReport generateReport() {
        List<QuestionMediaReference> allRefs = repository.findAllQuestionMediaReferences();
        Map<String, QuizMediaRecord> existingByFileName = repository.findAllQuizMediaByFileName();
        DiskScan diskScan = LegacyMediaInspector.scanFlatDirectory(mediaStorageDir);

        Map<String, List<QuestionMediaReference>> refsByFile = new TreeMap<>();
        List<Item> items = new ArrayList<>();
        int externalUrlCount = 0;
        int unsafeReferenceCount = 0;

        for (QuestionMediaReference ref : allRefs) {
            ParsedReference parsed = LegacyMediaReferenceParser.classify(ref.rawUrl());
            switch (parsed.type()) {
                case EMPTY -> {
                    // ignore
                }
                case EXTERNAL_URL -> {
                    externalUrlCount++;
                    items.add(new Item(Category.EXTERNAL_URL, null, 1, "EXTERNAL_URL"));
                }
                case UNSAFE_REFERENCE -> {
                    unsafeReferenceCount++;
                    items.add(new Item(Category.UNSAFE_REFERENCE, null, 1, "UNSAFE_REFERENCE"));
                }
                case INTERNAL_FILE -> refsByFile
                        .computeIfAbsent(parsed.fileName(), k -> new ArrayList<>())
                        .add(ref);
            }
        }

        int referencedValidCount = 0;
        int referencedInvalidStructureCount = 0;
        int referencedMissingOnDiskCount = 0;
        int alreadyManagedNonLegacyCount = 0;

        for (Map.Entry<String, List<QuestionMediaReference>> entry : refsByFile.entrySet()) {
            String fileName = entry.getKey();
            List<QuestionMediaReference> fileRefs = entry.getValue();
            QuizMediaRecord existing = existingByFileName.get(fileName);
            if (existing != null && !existing.legacy()) {
                alreadyManagedNonLegacyCount++;
                continue;
            }
            Set<QuizMediaKind> roles = EnumSet.noneOf(QuizMediaKind.class);
            for (QuestionMediaReference ref : fileRefs) {
                roles.add(ref.role());
            }
            ReferencedInspection inspection = LegacyMediaInspector.inspectReferencedFile(
                    mediaStorageDir, fileName, roles, validatorLimits);
            switch (inspection.outcome()) {
                case VALID -> {
                    referencedValidCount++;
                    items.add(new Item(Category.REFERENCED_VALID, fileName, fileRefs.size(), inspection.detailCode()));
                }
                case MISSING_ON_DISK -> {
                    referencedMissingOnDiskCount++;
                    items.add(new Item(Category.REFERENCED_MISSING_ON_DISK, fileName, fileRefs.size(), inspection.detailCode()));
                }
                case INVALID_STRUCTURE -> {
                    referencedInvalidStructureCount++;
                    items.add(new Item(Category.REFERENCED_INVALID_STRUCTURE, fileName, fileRefs.size(), inspection.detailCode()));
                }
            }
        }

        int unreferencedOnDiskCount = 0;
        for (String diskFile : diskScan.safeFileNames()) {
            if (refsByFile.containsKey(diskFile)) {
                continue;
            }
            QuizMediaRecord existing = existingByFileName.get(diskFile);
            if (existing != null && !existing.legacy()) {
                alreadyManagedNonLegacyCount++;
                continue;
            }
            unreferencedOnDiskCount++;
            items.add(new Item(Category.UNREFERENCED_ON_DISK, diskFile, 0, "UNREFERENCED"));
        }

        for (int i = 0; i < diskScan.unsafeDiskEntryCount(); i++) {
            items.add(new Item(Category.UNSAFE_DISK_ENTRY, null, 0, "UNSAFE_DISK_ENTRY"));
        }

        LegacyMediaReport report = new LegacyMediaReport(
                referencedValidCount,
                referencedInvalidStructureCount,
                referencedMissingOnDiskCount,
                unreferencedOnDiskCount,
                externalUrlCount,
                unsafeReferenceCount,
                diskScan.unsafeDiskEntryCount(),
                alreadyManagedNonLegacyCount,
                items);

        log.info("Legacy media M0 dry-run report: referencedValid={}, referencedInvalid={}, referencedMissing={}, "
                        + "unreferencedOnDisk={}, externalUrls={}, unsafeReferences={}, unsafeDiskEntries={}, managedNonLegacy={}",
                report.referencedValidCount(),
                report.referencedInvalidStructureCount(),
                report.referencedMissingOnDiskCount(),
                report.unreferencedOnDiskCount(),
                report.externalUrlCount(),
                report.unsafeReferenceCount(),
                report.unsafeDiskEntryCount(),
                report.alreadyManagedNonLegacyCount());

        return report;
    }
}
