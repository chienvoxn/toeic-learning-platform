package com.toeic.content.importing.entrypoints;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "import.exam")
public class ImportProperties {
    private boolean enabled = false;
    private boolean allowSyntheticSources = false;
    private String syntheticRegistryJson = "";
    private String stagingDir = "/var/toeic/import-staging";
    private long maxPackageBytes = 20_971_520L;
    private long maxExtractedBytes = 104_857_600L;
    private int maxEntries = 5000;
    private int maxRatio = 100;
    private int stagingTtlHours = 24;
    private int leaseSeconds = 300;
    private int maxConcurrent = 4;
    private long minFreeBytes = 104_857_600L;
    private int retryAfterSeconds = 15;
    private boolean sweeperEnabled = true;
    private int sweeperIntervalSeconds = 300;
    private int reconcileIntervalSeconds = 3600;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isAllowSyntheticSources() {
        return allowSyntheticSources;
    }

    public void setAllowSyntheticSources(boolean allowSyntheticSources) {
        this.allowSyntheticSources = allowSyntheticSources;
    }

    public String getSyntheticRegistryJson() {
        return syntheticRegistryJson;
    }

    public void setSyntheticRegistryJson(String syntheticRegistryJson) {
        this.syntheticRegistryJson = syntheticRegistryJson;
    }

    public String getStagingDir() {
        return stagingDir;
    }

    public void setStagingDir(String stagingDir) {
        this.stagingDir = stagingDir;
    }

    public long getMaxPackageBytes() {
        return maxPackageBytes;
    }

    public void setMaxPackageBytes(long maxPackageBytes) {
        this.maxPackageBytes = maxPackageBytes;
    }

    public long getMaxExtractedBytes() {
        return maxExtractedBytes;
    }

    public void setMaxExtractedBytes(long maxExtractedBytes) {
        this.maxExtractedBytes = maxExtractedBytes;
    }

    public int getMaxEntries() {
        return maxEntries;
    }

    public void setMaxEntries(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    public int getMaxRatio() {
        return maxRatio;
    }

    public void setMaxRatio(int maxRatio) {
        this.maxRatio = maxRatio;
    }

    public int getStagingTtlHours() {
        return stagingTtlHours;
    }

    public void setStagingTtlHours(int stagingTtlHours) {
        this.stagingTtlHours = stagingTtlHours;
    }

    public int getLeaseSeconds() {
        return leaseSeconds;
    }

    public void setLeaseSeconds(int leaseSeconds) {
        this.leaseSeconds = leaseSeconds;
    }

    public int getMaxConcurrent() {
        return maxConcurrent;
    }

    public void setMaxConcurrent(int maxConcurrent) {
        this.maxConcurrent = maxConcurrent;
    }

    public long getMinFreeBytes() {
        return minFreeBytes;
    }

    public void setMinFreeBytes(long minFreeBytes) {
        this.minFreeBytes = minFreeBytes;
    }

    public int getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    public void setRetryAfterSeconds(int retryAfterSeconds) {
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public boolean isSweeperEnabled() {
        return sweeperEnabled;
    }

    public void setSweeperEnabled(boolean sweeperEnabled) {
        this.sweeperEnabled = sweeperEnabled;
    }

    public int getSweeperIntervalSeconds() {
        return sweeperIntervalSeconds;
    }

    public void setSweeperIntervalSeconds(int sweeperIntervalSeconds) {
        this.sweeperIntervalSeconds = sweeperIntervalSeconds;
    }

    public int getReconcileIntervalSeconds() {
        return reconcileIntervalSeconds;
    }

    public void setReconcileIntervalSeconds(int reconcileIntervalSeconds) {
        this.reconcileIntervalSeconds = reconcileIntervalSeconds;
    }

    public void validateRecoveryConfig() {
        if (sweeperEnabled) {
            if (sweeperIntervalSeconds <= 0) {
                throw new IllegalStateException("IMPORT_SWEEPER_INTERVAL_SECONDS must be > 0");
            }
            if (reconcileIntervalSeconds <= 0) {
                throw new IllegalStateException("IMPORT_RECONCILE_INTERVAL_SECONDS must be > 0");
            }
        }
    }

    public void validateWhenEnabled() {
        if (!enabled) {
            return;
        }
        if (stagingDir == null || stagingDir.isBlank()) {
            throw new IllegalStateException("IMPORT_STAGING_DIR must not be blank when IMPORT_EXAM_ENABLED=true");
        }
        if (maxPackageBytes <= 0) {
            throw new IllegalStateException("IMPORT_MAX_PACKAGE_BYTES must be > 0");
        }
        if (maxExtractedBytes <= 0) {
            throw new IllegalStateException("IMPORT_MAX_EXTRACTED_BYTES must be > 0");
        }
        if (maxEntries <= 0) {
            throw new IllegalStateException("IMPORT_MAX_ENTRIES must be > 0");
        }
        if (maxRatio <= 0) {
            throw new IllegalStateException("IMPORT_MAX_RATIO must be > 0");
        }
        if (stagingTtlHours <= 0) {
            throw new IllegalStateException("IMPORT_STAGING_TTL_HOURS must be > 0");
        }
        if (leaseSeconds <= 0) {
            throw new IllegalStateException("IMPORT_LEASE_SECONDS must be > 0");
        }
        if (maxConcurrent <= 0) {
            throw new IllegalStateException("IMPORT_MAX_CONCURRENT must be > 0");
        }
        if (minFreeBytes < 0) {
            throw new IllegalStateException("IMPORT_MIN_FREE_BYTES must be >= 0");
        }
        if (retryAfterSeconds <= 0) {
            throw new IllegalStateException("IMPORT_RETRY_AFTER_SECONDS must be > 0");
        }
    }
}
