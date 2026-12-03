package com.toeic.content.provenance.adapters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.data.SourceApprovalRegistrySyncService;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SourceApprovalRegistryLoaderTest {
    private final SourceApprovalRegistryLoader loader = new SourceApprovalRegistryLoader();

    private ByteArrayInputStream stream(String json) {
        return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
    }

    private String validEntryJson(String sourceId, String revision, String sha256, String approvedAt, String kind) {
        return """
                {
                  "sourceId": "%s",
                  "revision": "%s",
                  "kind": "%s",
                  "licenseSpdx": "CC-BY-4.0",
                  "licenseTextSha256": "%s",
                  "attributionRequired": true,
                  "allowedResourceKinds": ["EXAM", "READING_PART_5"],
                  "thirdPartyPolicy": "DENY",
                  "approvalRef": "APR-SYNTH-001",
                  "approvedAt": "%s"
                }
                """.formatted(sourceId, revision, kind, sha256, approvedAt);
    }

    @Test
    void defaultClasspathRegistryLoadsAsEmpty() {
        SourceApprovalRegistry registry = loader.loadFromClasspath(SourceApprovalRegistrySyncService.DEFAULT_REGISTRY_RESOURCE);
        assertTrue(registry.entries().isEmpty());
    }

    @Test
    void validRegistryLoadsSuccessfully() {
        String json = """
                {
                  "entries": [%s]
                }
                """.formatted(validEntryJson("synthetic/src", "v1", "a".repeat(64), "2026-12-03T00:00:00Z", "DATASET"));
        SourceApprovalRegistry registry = loader.load(stream(json));
        assertEquals(1, registry.entries().size());
        assertEquals("synthetic/src@v1", registry.entries().get(0).compositeSourceId());
    }

    @Test
    void malformedJsonFailsClosed() {
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream("{bad json")));
    }

    @Test
    void unknownFieldFailsClosed() {
        String json = """
                {
                  "entries": [],
                  "extraField": 123
                }
                """;
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream(json)));
    }

    @Test
    void missingRequiredFieldFailsClosed() {
        String json = """
                {
                  "entries": [
                    {
                      "sourceId": "synthetic/src",
                      "revision": "v1"
                    }
                  ]
                }
                """;
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream(json)));
    }

    @Test
    void duplicateSourceIdAndRevisionFailsClosed() {
        String entry = validEntryJson("synthetic/src", "v1", "a".repeat(64), "2026-12-03T00:00:00Z", "DATASET");
        String json = """
                {
                  "entries": [%s, %s]
                }
                """.formatted(entry, entry);
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream(json)));
    }

    @Test
    void invalidSha256FailsClosed() {
        String json = """
                {
                  "entries": [%s]
                }
                """.formatted(validEntryJson("synthetic/src", "v1", "not-a-sha256", "2026-12-03T00:00:00Z", "DATASET"));
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream(json)));
    }

    @Test
    void invalidApprovedAtFailsClosed() {
        String json = """
                {
                  "entries": [%s]
                }
                """.formatted(validEntryJson("synthetic/src", "v1", "a".repeat(64), "not-a-date", "DATASET"));
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream(json)));
    }

    @Test
    void invalidEnumFailsClosed() {
        String json = """
                {
                  "entries": [%s]
                }
                """.formatted(validEntryJson("synthetic/src", "v1", "a".repeat(64), "2026-12-03T00:00:00Z", "UNKNOWN_KIND"));
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream(json)));
    }

    @Test
    void reservedAtSignInSourceIdOrRevisionFailsClosed() {
        String badSourceId = """
                {
                  "entries": [%s]
                }
                """.formatted(validEntryJson("org/set@model", "v1", "a".repeat(64), "2026-12-03T00:00:00Z", "DATASET"));
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream(badSourceId)));

        String badRevision = """
                {
                  "entries": [%s]
                }
                """.formatted(validEntryJson("org/set", "model@v1", "a".repeat(64), "2026-12-03T00:00:00Z", "DATASET"));
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream(badRevision)));
    }
}
