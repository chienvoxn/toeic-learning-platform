package com.toeic.content.provenance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toeic.content.importing.entrypoints.ImportConfiguration;
import com.toeic.content.importing.entrypoints.ImportProperties;
import com.toeic.content.provenance.adapters.SourceApprovalRegistryException;
import com.toeic.content.provenance.adapters.SourceApprovalRegistryLoader;
import com.toeic.content.provenance.core.PackageSourceDeclaration;
import com.toeic.content.provenance.core.ProvenanceErrorCode;
import com.toeic.content.provenance.core.ResourceKind;
import com.toeic.content.provenance.core.SourceApprovalEntry;
import com.toeic.content.provenance.core.SourceApprovalMatcher;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.core.SourceKind;
import com.toeic.content.provenance.core.SourceMatchResult;
import com.toeic.content.provenance.core.ThirdPartyPolicy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SyntheticRegistryTest {

    private static final String SHA256_A = "a".repeat(64);

    @TempDir
    Path tempDir;

    @Test
    void matcherRejectsSyntheticEntryWhenDisabled() {
        SourceApprovalEntry entry = syntheticEntry("synthetic-demo", "1.0.0");
        SourceApprovalRegistry registry = new SourceApprovalRegistry(List.of(entry));
        SourceApprovalMatcher matcher = new SourceApprovalMatcher(false);

        SourceMatchResult result = matcher.match(registry, declaration("synthetic-demo", "1.0.0"));

        assertFalse(result.approved());
        assertEquals(ProvenanceErrorCode.SOURCE_NOT_APPROVED, result.errorCode());
    }

    @Test
    void matcherApprovesSyntheticEntryWhenEnabled() {
        SourceApprovalEntry entry = syntheticEntry("synthetic-demo", "1.0.0");
        SourceApprovalRegistry registry = new SourceApprovalRegistry(List.of(entry));
        SourceApprovalMatcher matcher = new SourceApprovalMatcher(true);

        SourceMatchResult result = matcher.match(registry, declaration("synthetic-demo", "1.0.0"));

        assertTrue(result.approved());
        assertEquals(entry, result.resolvedEntry());
    }

    @Test
    void loaderLoadsValidSyntheticJson() {
        SourceApprovalRegistry registry = new SourceApprovalRegistryLoader()
                .loadSyntheticFromJson(validSyntheticJson("SYNTHETIC_TEST"));

        assertEquals(1, registry.entries().size());
        assertEquals(SourceKind.SYNTHETIC_TEST, registry.entries().get(0).kind());
    }

    @Test
    void loaderRejectsNonSyntheticEntryInSyntheticJson() {
        assertThrows(SourceApprovalRegistryException.class,
                () -> new SourceApprovalRegistryLoader().loadSyntheticFromJson(validSyntheticJson("DATASET")));
    }

    @Test
    void loaderFailsOnMalformedOrBlankJson() {
        assertThrows(SourceApprovalRegistryException.class,
                () -> new SourceApprovalRegistryLoader().loadSyntheticFromJson(""));
        assertThrows(SourceApprovalRegistryException.class,
                () -> new SourceApprovalRegistryLoader().loadSyntheticFromJson("{not-valid-json"));
    }

    @Test
    void importConfigurationIgnoresSyntheticJsonWhenFlagDisabled() {
        ImportProperties props = new ImportProperties();
        props.setEnabled(true);
        props.setAllowSyntheticSources(false);
        props.setSyntheticRegistryJson(validSyntheticJson("SYNTHETIC_TEST"));

        SourceApprovalRegistry registry = new ImportConfiguration().sourceApprovalRegistry(props);
        assertTrue(registry.entries().isEmpty());
    }

    @Test
    void importConfigurationFailsWhenFlagEnabledWithoutJson() {
        ImportProperties props = new ImportProperties();
        props.setEnabled(true);
        props.setAllowSyntheticSources(true);
        props.setSyntheticRegistryJson("");

        assertThrows(IllegalStateException.class,
                () -> new ImportConfiguration().sourceApprovalRegistry(props));
    }

    @Test
    void importConfigurationLoadsSyntheticWhenFlagEnabled() {
        ImportProperties props = new ImportProperties();
        props.setEnabled(true);
        props.setAllowSyntheticSources(true);
        props.setSyntheticRegistryJson(validSyntheticJson("SYNTHETIC_TEST"));

        SourceApprovalRegistry registry = new ImportConfiguration().sourceApprovalRegistry(props);
        assertEquals(1, registry.entries().size());
        assertTrue(registry.find("synthetic-demo", "1.0.0").isPresent());
    }

    private static SourceApprovalEntry syntheticEntry(String sourceId, String revision) {
        return new SourceApprovalEntry(
                sourceId,
                revision,
                SourceKind.SYNTHETIC_TEST,
                "CC0-1.0",
                SHA256_A,
                false,
                Set.of(ResourceKind.EXAM),
                ThirdPartyPolicy.DENY,
                "E2E-SYNTHETIC-DEMO",
                OffsetDateTime.parse("2026-01-01T00:00:00Z")
        );
    }

    private static PackageSourceDeclaration declaration(String sourceId, String revision) {
        return new PackageSourceDeclaration(
                sourceId,
                revision,
                ResourceKind.EXAM,
                "CC0-1.0",
                SourceKind.SYNTHETIC_TEST,
                "E2E-SYNTHETIC-DEMO",
                false,
                false,
                SHA256_A
        );
    }

    private static String validSyntheticJson(String kind) {
        return """
                {
                  "entries": [
                    {
                      "sourceId": "synthetic-demo",
                      "revision": "1.0.0",
                      "kind": "%s",
                      "licenseSpdx": "CC0-1.0",
                      "licenseTextSha256": "%s",
                      "attributionRequired": false,
                      "allowedResourceKinds": ["EXAM"],
                      "thirdPartyPolicy": "DENY",
                      "approvalRef": "E2E-SYNTHETIC-DEMO",
                      "approvedAt": "2026-01-01T00:00:00Z"
                    }
                  ]
                }
                """.formatted(kind, SHA256_A);
    }
}
