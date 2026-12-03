package com.toeic.content.provenance.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SourceApprovalMatcherTest {
    private static final String VALID_SHA = "a".repeat(64);
    private final SourceApprovalMatcher matcher = new SourceApprovalMatcher();

    private SourceApprovalEntry sampleEntry(ThirdPartyPolicy policy) {
        return new SourceApprovalEntry(
                "synthetic/sample-source",
                "rev-1",
                SourceKind.DATASET,
                "CC-BY-4.0",
                VALID_SHA,
                true,
                Set.of(ResourceKind.EXAM, ResourceKind.READING_PART_5),
                policy,
                "APR-2026-001",
                OffsetDateTime.parse("2026-12-03T00:00:00Z")
        );
    }

    @Test
    void emptyRegistryRejectsAllWithSourceNotApproved() {
        var result = matcher.match(
                SourceApprovalRegistry.empty(),
                new PackageSourceDeclaration("synthetic/sample-source", "rev-1", ResourceKind.EXAM, null, null, null, null, null, null)
        );
        assertFalse(result.approved());
        assertEquals(ProvenanceErrorCode.SOURCE_NOT_APPROVED, result.errorCode());
        assertNull(result.resolvedEntry());
    }

    @Test
    void unknownSourceOrRevisionReturnsSourceNotApproved() {
        var registry = new SourceApprovalRegistry(List.of(sampleEntry(ThirdPartyPolicy.DENY)));
        var result = matcher.match(
                registry,
                new PackageSourceDeclaration("synthetic/sample-source", "rev-2", ResourceKind.EXAM, null, null, null, null, null, null)
        );
        assertFalse(result.approved());
        assertEquals(ProvenanceErrorCode.SOURCE_NOT_APPROVED, result.errorCode());
    }

    @Test
    void matchingDeclarationResolvesRegistryValues() {
        var entry = sampleEntry(ThirdPartyPolicy.DENY);
        var registry = new SourceApprovalRegistry(List.of(entry));
        var result = matcher.match(
                registry,
                new PackageSourceDeclaration("synthetic/sample-source", "rev-1", ResourceKind.EXAM, null, null, null, null, false, VALID_SHA)
        );
        assertTrue(result.approved());
        assertNotNull(result.resolvedEntry());
        assertEquals("CC-BY-4.0", result.resolvedEntry().licenseSpdx());
        assertEquals(SourceKind.DATASET, result.resolvedEntry().kind());
        assertEquals("APR-2026-001", result.resolvedEntry().approvalRef());
        assertTrue(result.resolvedEntry().attributionRequired());
    }

    @Test
    void conflictingDeclaredFieldsReturnSourceMismatch() {
        var registry = new SourceApprovalRegistry(List.of(sampleEntry(ThirdPartyPolicy.DENY)));

        assertEquals(ProvenanceErrorCode.SOURCE_MISMATCH,
                matcher.match(registry, new PackageSourceDeclaration("synthetic/sample-source", "rev-1", ResourceKind.EXAM, "MIT", null, null, null, null, null)).errorCode());

        assertEquals(ProvenanceErrorCode.SOURCE_MISMATCH,
                matcher.match(registry, new PackageSourceDeclaration("synthetic/sample-source", "rev-1", ResourceKind.EXAM, null, SourceKind.GITHUB_REPO, null, null, null, null)).errorCode());

        assertEquals(ProvenanceErrorCode.SOURCE_MISMATCH,
                matcher.match(registry, new PackageSourceDeclaration("synthetic/sample-source", "rev-1", ResourceKind.EXAM, null, null, "APR-OTHER", null, null, null)).errorCode());

        assertEquals(ProvenanceErrorCode.SOURCE_MISMATCH,
                matcher.match(registry, new PackageSourceDeclaration("synthetic/sample-source", "rev-1", ResourceKind.EXAM, null, null, null, false, null, null)).errorCode());

        assertEquals(ProvenanceErrorCode.SOURCE_MISMATCH,
                matcher.match(registry, new PackageSourceDeclaration("synthetic/sample-source", "rev-1", ResourceKind.EXAM, null, null, null, null, null, "b".repeat(64))).errorCode());
    }

    @Test
    void thirdPartyTrueIsRejectedAndCannotRemoveRegistryRestriction() {
        var registryAllow = new SourceApprovalRegistry(List.of(sampleEntry(ThirdPartyPolicy.ALLOW)));
        var res1 = matcher.match(registryAllow,
                new PackageSourceDeclaration("synthetic/sample-source", "rev-1", ResourceKind.EXAM, null, null, null, null, true, null));
        assertFalse(res1.approved());
        assertEquals(ProvenanceErrorCode.THIRD_PARTY_NOT_ALLOWED, res1.errorCode());

        var registryDeny = new SourceApprovalRegistry(List.of(sampleEntry(ThirdPartyPolicy.DENY)));
        var res2 = matcher.match(registryDeny,
                new PackageSourceDeclaration("synthetic/sample-source", "rev-1", ResourceKind.EXAM, null, null, null, null, false, null));
        assertTrue(res2.approved());
        assertEquals(ThirdPartyPolicy.DENY, res2.resolvedEntry().thirdPartyPolicy());
    }

    @Test
    void disallowedResourceKindIsRejected() {
        var registry = new SourceApprovalRegistry(List.of(sampleEntry(ThirdPartyPolicy.DENY)));
        var res = matcher.match(registry,
                new PackageSourceDeclaration("synthetic/sample-source", "rev-1", ResourceKind.LISTENING_AUDIO, null, null, null, null, null, null));
        assertFalse(res.approved());
        assertEquals(ProvenanceErrorCode.RESOURCE_KIND_NOT_ALLOWED, res.errorCode());
    }

    @Test
    void nullResourceKindIsRejected() {
        var registry = new SourceApprovalRegistry(List.of(sampleEntry(ThirdPartyPolicy.DENY)));
        var res = matcher.match(registry,
                new PackageSourceDeclaration("synthetic/sample-source", "rev-1", null, null, null, null, null, null, null));
        assertFalse(res.approved());
        assertEquals(ProvenanceErrorCode.RESOURCE_KIND_NOT_ALLOWED, res.errorCode());
    }
}
