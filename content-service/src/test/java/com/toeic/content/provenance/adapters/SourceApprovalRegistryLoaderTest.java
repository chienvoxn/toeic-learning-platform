package com.toeic.content.provenance.adapters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.data.SourceApprovalRegistrySyncService;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;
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

    private static final Map<String, String> METADATA = Map.of(
            "name", "Fictional source",
            "url", "https://example.test/fixture",
            "retrievedAt", "2020-05-01T10:00:00+07:00",
            "attributionText", "Fictional credit");

    @Test
    void syntheticEntryWithoutMetadataRemainsValid() {
        assertEquals(1, loadEntry("SYNTHETIC_TEST", Map.of()).entries().size());
    }

    @Test
    void realEntryAcceptsCompleteMetadata() {
        assertEquals(1, loadEntry("DATASET", METADATA).entries().size());
    }

    @Test
    void realEntryWithoutRequiredAttributionAcceptsAbsentCredit() {
        var entry = entryJson("DATASET", METADATA);
        entry.put("attributionRequired", false);
        entry.remove("attributionText");
        assertEquals(1, loader.load(stream("{\"entries\":[" + entry + "]}")).entries().size());
    }

    @ParameterizedTest
    @MethodSource("invalidMetadata")
    void rejectsInvalidMetadataWithFieldName(String field, String value) {
        var metadata = new java.util.HashMap<>(METADATA);
        if (value == null) {
            metadata.remove(field);
        } else {
            metadata.put(field, value);
        }
        var error = assertThrows(SourceApprovalRegistryException.class, () -> loadEntry("DATASET", metadata));
        assertTrue(error.getMessage().contains("'" + field + "'"), error::getMessage);
    }

    private static Stream<Arguments> invalidMetadata() {
        return Stream.of(
                Arguments.of("name", null),
                Arguments.of("name", " "),
                Arguments.of("name", "a".repeat(201)),
                Arguments.of("name", "bad\nname"),
                Arguments.of("url", null),
                Arguments.of("url", "ftp://example.test/file"),
                Arguments.of("url", "https:///file"),
                Arguments.of("url", "https://user:credential@example.test/file"),
                Arguments.of("url", "https://example.test/\tfile"),
                Arguments.of("url", "https://example.test/" + "a".repeat(2048)),
                Arguments.of("retrievedAt", null),
                Arguments.of("retrievedAt", "2020-05-01T10:00:00"),
                Arguments.of("retrievedAt", "invalid"),
                Arguments.of("retrievedAt", OffsetDateTime.now().plusDays(2).toString()),
                Arguments.of("attributionText", null),
                Arguments.of("attributionText", " "),
                Arguments.of("attributionText", "a".repeat(2001)),
                Arguments.of("unknownMetadata", "unexpected"));
    }

    private SourceApprovalRegistry loadEntry(String kind, Map<String, String> metadata) {
        return loader.load(stream("{\"entries\":[" + entryJson(kind, metadata) + "]}"));
    }

    private tools.jackson.databind.node.ObjectNode entryJson(String kind, Map<String, String> metadata) {
        var entry = (tools.jackson.databind.node.ObjectNode) JsonMapper.builder().build().readTree(
                validEntryJson("synthetic/src", "v1", "a".repeat(64), "2020-06-01T00:00:00Z", kind));
        metadata.forEach(entry::put);
        return entry;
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
                """.formatted(validEntryJson("synthetic/src", "v1", "a".repeat(64), "2026-12-03T00:00:00Z", "SYNTHETIC_TEST"));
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
        String entry = validEntryJson("synthetic/src", "v1", "a".repeat(64), "2026-12-03T00:00:00Z", "SYNTHETIC_TEST");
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
                """.formatted(validEntryJson("synthetic/src", "v1", "not-a-sha256", "2026-12-03T00:00:00Z", "SYNTHETIC_TEST"));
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
                """.formatted(validEntryJson("org/set@model", "v1", "a".repeat(64), "2026-12-03T00:00:00Z", "SYNTHETIC_TEST"));
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream(badSourceId)));

        String badRevision = """
                {
                  "entries": [%s]
                }
                """.formatted(validEntryJson("org/set", "model@v1", "a".repeat(64), "2026-12-03T00:00:00Z", "SYNTHETIC_TEST"));
        assertThrows(SourceApprovalRegistryException.class, () -> loader.load(stream(badRevision)));
    }
}
