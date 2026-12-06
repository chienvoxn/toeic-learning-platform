package com.toeic.content.provenance.adapters;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.toeic.content.provenance.core.ResourceKind;
import com.toeic.content.provenance.core.SourceApprovalEntry;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.core.SourceKind;
import com.toeic.content.provenance.core.ThirdPartyPolicy;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public class SourceApprovalRegistryLoader {
    private static final Duration RETRIEVED_AT_CLOCK_SKEW = Duration.ofMinutes(5);
    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final Set<String> ROOT_FIELDS = Set.of("entries");
    private static final Set<String> ENTRY_FIELDS = Set.of(
            "sourceId",
            "revision",
            "kind",
            "licenseSpdx",
            "licenseTextSha256",
            "attributionRequired",
            "allowedResourceKinds",
            "thirdPartyPolicy",
            "approvalRef",
            "approvedAt",
            "name",
            "url",
            "retrievedAt",
            "attributionText"
    );

    private final ObjectMapper objectMapper;

    public SourceApprovalRegistryLoader() {
        this.objectMapper = JsonMapper.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
    }

    public SourceApprovalRegistry loadFromClasspath(String resourcePath) {
        try (InputStream in = SourceApprovalRegistryLoader.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new SourceApprovalRegistryException("Registry resource not found: " + resourcePath);
            }
            return load(in);
        } catch (IOException e) {
            throw new SourceApprovalRegistryException("Failed to read registry resource: " + resourcePath, e);
        }
    }

    public SourceApprovalRegistry loadFromFile(Path path) {
        if (path == null || !Files.exists(path) || !Files.isRegularFile(path)) {
            throw new SourceApprovalRegistryException("Registry file not found: " + path);
        }
        try (InputStream in = Files.newInputStream(path)) {
            return load(in);
        } catch (IOException e) {
            throw new SourceApprovalRegistryException("Failed to read registry file: " + path, e);
        }
    }

    public SourceApprovalRegistry loadSyntheticFromFile(Path path) {
        return validateSynthetic(loadFromFile(path));
    }

    public SourceApprovalRegistry loadSyntheticFromJson(String json) {
        if (json == null || json.isBlank()) {
            throw new SourceApprovalRegistryException("Synthetic registry JSON must not be blank");
        }
        try (InputStream in = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))) {
            return validateSynthetic(load(in));
        } catch (IOException e) {
            throw new SourceApprovalRegistryException("Failed to read synthetic registry JSON", e);
        }
    }

    private SourceApprovalRegistry validateSynthetic(SourceApprovalRegistry registry) {
        for (SourceApprovalEntry entry : registry.entries()) {
            if (entry.kind() != SourceKind.SYNTHETIC_TEST) {
                throw new SourceApprovalRegistryException(
                        "Synthetic registry entry must have kind SYNTHETIC_TEST: "
                                + entry.sourceId() + "@" + entry.revision()
                );
            }
        }
        return registry;
    }

    public SourceApprovalRegistry load(InputStream inputStream) {
        if (inputStream == null) {
            throw new SourceApprovalRegistryException("Registry input stream must not be null");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(inputStream);
        } catch (JacksonException e) {
            throw new SourceApprovalRegistryException("Invalid JSON in source approval registry", e);
        }
        return parseRoot(root);
    }

    private SourceApprovalRegistry parseRoot(JsonNode root) {
        if (root == null || !root.isObject()) {
            throw new SourceApprovalRegistryException("Registry root must be a JSON object");
        }
        root.propertyNames().forEach(field -> {
            if (!ROOT_FIELDS.contains(field)) {
                throw new SourceApprovalRegistryException("Unknown root field in registry: " + field);
            }
        });
        JsonNode entriesNode = root.get("entries");
        if (entriesNode == null || !entriesNode.isArray()) {
            throw new SourceApprovalRegistryException("Registry 'entries' must be a JSON array");
        }

        List<SourceApprovalEntry> entries = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        for (int i = 0; i < entriesNode.size(); i++) {
            SourceApprovalEntry entry = parseEntry(entriesNode.get(i), i);
            String key = entry.sourceId() + "@" + entry.revision();
            if (!seenKeys.add(key)) {
                throw new SourceApprovalRegistryException("Duplicate (sourceId, revision) in registry: " + key);
            }
            entries.add(entry);
        }
        return new SourceApprovalRegistry(entries);
    }

    private SourceApprovalEntry parseEntry(JsonNode node, int index) {
        if (node == null || !node.isObject()) {
            throw new SourceApprovalRegistryException("Registry entry at index " + index + " must be a JSON object");
        }
        node.propertyNames().forEach(field -> {
            if (!ENTRY_FIELDS.contains(field)) {
                throw new SourceApprovalRegistryException("Unknown field '" + field + "' in registry entry " + index);
            }
        });

        String sourceId = requireNonBlankText(node, "sourceId", index);
        if (sourceId.contains("@")) {
            throw new SourceApprovalRegistryException("Field 'sourceId' must not contain reserved character '@' at entry " + index);
        }
        String revision = requireNonBlankText(node, "revision", index);
        if (revision.contains("@")) {
            throw new SourceApprovalRegistryException("Field 'revision' must not contain reserved character '@' at entry " + index);
        }
        SourceKind kind = parseEnum(requireNonBlankText(node, "kind", index), SourceKind.class, "kind", index);
        String licenseSpdx = requireNonBlankText(node, "licenseSpdx", index);
        String licenseTextSha256 = requireNonBlankText(node, "licenseTextSha256", index);
        if (!SHA256_HEX.matcher(licenseTextSha256).matches()) {
            throw new SourceApprovalRegistryException("Invalid licenseTextSha256 at entry " + index);
        }
        boolean attributionRequired = requireBoolean(node, "attributionRequired", index);
        Set<ResourceKind> allowedResourceKinds = parseResourceKinds(node, index);
        ThirdPartyPolicy thirdPartyPolicy = parseEnum(
                requireNonBlankText(node, "thirdPartyPolicy", index),
                ThirdPartyPolicy.class,
                "thirdPartyPolicy",
                index
        );
        String approvalRef = requireNonBlankText(node, "approvalRef", index);
        OffsetDateTime approvedAt = parseOffsetDateTime(requireNonBlankText(node, "approvedAt", index), "approvedAt", index);

        boolean metadataRequired = kind != SourceKind.SYNTHETIC_TEST;
        String name = metadataText(node, "name", index, metadataRequired, 200);
        String url = metadataText(node, "url", index, metadataRequired, 2048);
        validateSourceUrl(url, index);
        OffsetDateTime retrievedAt = parseRetrievedAt(node, index, metadataRequired);
        String attributionText = metadataText(node, "attributionText", index,
                metadataRequired && attributionRequired, 2000);

        return new SourceApprovalEntry(
                sourceId,
                revision,
                kind,
                licenseSpdx,
                licenseTextSha256.toLowerCase(),
                attributionRequired,
                Set.copyOf(allowedResourceKinds),
                thirdPartyPolicy,
                approvalRef,
                approvedAt,
                name,
                url,
                retrievedAt,
                attributionText
        );
    }

    private String metadataText(JsonNode node, String field, int index, boolean required, int maxLength) {
        if (!required && !node.has(field)) {
            return null;
        }
        String value = requireNonBlankText(node, field, index);
        if (value.codePointCount(0, value.length()) > maxLength || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new SourceApprovalRegistryException("Invalid '" + field + "' at entry " + index);
        }
        return value;
    }

    private void validateSourceUrl(String raw, int index) {
        if (raw == null) {
            return;
        }
        try {
            URI uri = new URI(raw);
            if (("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null) {
                return;
            }
        } catch (URISyntaxException ignored) {
            // Report the field without echoing a URL that could contain credentials.
        }
        throw new SourceApprovalRegistryException("Invalid HTTP(S) 'url' at entry " + index);
    }

    private OffsetDateTime parseRetrievedAt(JsonNode node, int index, boolean required) {
        if (!required && !node.has("retrievedAt")) {
            return null;
        }
        OffsetDateTime retrievedAt = parseOffsetDateTime(requireNonBlankText(node, "retrievedAt", index), "retrievedAt", index);
        if (retrievedAt.toInstant().isAfter(Instant.now().plus(RETRIEVED_AT_CLOCK_SKEW))) {
            throw new SourceApprovalRegistryException("Future 'retrievedAt' at entry " + index);
        }
        return retrievedAt;
    }

    private String requireNonBlankText(JsonNode node, String field, int index) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new SourceApprovalRegistryException("Missing or blank '" + field + "' at entry " + index);
        }
        return value.asText();
    }

    private boolean requireBoolean(JsonNode node, String field, int index) {
        JsonNode value = node.get(field);
        if (value == null || !value.isBoolean()) {
            throw new SourceApprovalRegistryException("Missing or non-boolean '" + field + "' at entry " + index);
        }
        return value.asBoolean();
    }

    private Set<ResourceKind> parseResourceKinds(JsonNode node, int index) {
        JsonNode array = node.get("allowedResourceKinds");
        if (array == null || !array.isArray() || array.isEmpty()) {
            throw new SourceApprovalRegistryException("Missing or empty 'allowedResourceKinds' at entry " + index);
        }
        Set<ResourceKind> result = new LinkedHashSet<>();
        for (JsonNode item : array) {
            if (!item.isTextual() || item.asText().isBlank()) {
                throw new SourceApprovalRegistryException("Invalid resource kind in 'allowedResourceKinds' at entry " + index);
            }
            result.add(parseEnum(item.asText(), ResourceKind.class, "allowedResourceKinds", index));
        }
        return result;
    }

    private <E extends Enum<E>> E parseEnum(String raw, Class<E> enumClass, String field, int index) {
        try {
            return Enum.valueOf(enumClass, raw);
        } catch (IllegalArgumentException e) {
            throw new SourceApprovalRegistryException("Invalid enum value '" + raw + "' for '" + field + "' at entry " + index, e);
        }
    }

    private OffsetDateTime parseOffsetDateTime(String raw, String field, int index) {
        try {
            return OffsetDateTime.parse(raw);
        } catch (DateTimeParseException e) {
            throw new SourceApprovalRegistryException("Invalid ISO-8601 '" + field + "' at entry " + index);
        }
    }
}
