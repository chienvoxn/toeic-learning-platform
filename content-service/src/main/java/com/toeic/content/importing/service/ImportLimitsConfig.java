package com.toeic.content.importing.service;

import com.toeic.content.importing.core.SafeZipReader;
import com.toeic.content.importing.core.Sha256;
import com.toeic.content.importing.examschema.ExamValidationLimits;
import java.time.Duration;

public record ImportLimitsConfig(
        long maxPackageBytes,
        long minFreeBytes,
        Duration stagingTtl,
        ExamValidationLimits examValidationLimits,
        SafeZipReader.Limits archiveLimits,
        int previewPageSize
) {
    public static final long DEFAULT_MAX_PACKAGE_BYTES = Sha256.DEFAULT_MAX_PACKAGE_BYTES; // 20 MiB
    public static final long DEFAULT_MIN_FREE_BYTES = 100L * 1024 * 1024; // 100 MiB
    public static final Duration DEFAULT_STAGING_TTL = Duration.ofHours(24);
    public static final int DEFAULT_PREVIEW_PAGE_SIZE = 20;

    public ImportLimitsConfig {
        if (maxPackageBytes <= 0 || minFreeBytes < 0 || stagingTtl == null || stagingTtl.isNegative()
                || stagingTtl.isZero() || previewPageSize <= 0) {
            throw new IllegalArgumentException("Invalid import limits configuration");
        }
        examValidationLimits = examValidationLimits == null ? ExamValidationLimits.defaults() : examValidationLimits;
        archiveLimits = archiveLimits == null ? SafeZipReader.DEFAULT_LIMITS : archiveLimits;
    }

    public static ImportLimitsConfig defaults() {
        return new ImportLimitsConfig(
                DEFAULT_MAX_PACKAGE_BYTES,
                DEFAULT_MIN_FREE_BYTES,
                DEFAULT_STAGING_TTL,
                ExamValidationLimits.defaults(),
                SafeZipReader.DEFAULT_LIMITS,
                DEFAULT_PREVIEW_PAGE_SIZE
        );
    }
}
