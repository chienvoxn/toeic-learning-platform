package com.toeic.content.media.core;

import java.util.Locale;
import java.util.Optional;

/**
 * Pure parser and path-safety guard for legacy quiz media URLs stored in {@code toeic_questions}.
 * Never touches the filesystem.
 */
public final class LegacyMediaReferenceParser {
    public static final String LEGACY_MEDIA_PREFIX = "/ms/v1/contents/media/";
    private static final int MAX_FILE_NAME_LENGTH = 512;

    private LegacyMediaReferenceParser() {}

    public enum ReferenceType {
        EMPTY,
        INTERNAL_FILE,
        EXTERNAL_URL,
        UNSAFE_REFERENCE
    }

    public record ParsedReference(ReferenceType type, String fileName) {
        public static ParsedReference empty() {
            return new ParsedReference(ReferenceType.EMPTY, null);
        }

        public static ParsedReference internalFile(String fileName) {
            return new ParsedReference(ReferenceType.INTERNAL_FILE, fileName);
        }

        public static ParsedReference externalUrl() {
            return new ParsedReference(ReferenceType.EXTERNAL_URL, null);
        }

        public static ParsedReference unsafeReference() {
            return new ParsedReference(ReferenceType.UNSAFE_REFERENCE, null);
        }
    }

    public record DeclaredFormat(
            MediaValidators.Kind validatorKind,
            QuizMediaKind mediaKind,
            String declaredMime
    ) {}

    public static ParsedReference classify(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return ParsedReference.empty();
        }
        String trimmed = rawUrl.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("//")) {
            return ParsedReference.externalUrl();
        }
        if (trimmed.startsWith(LEGACY_MEDIA_PREFIX)) {
            String candidate = trimmed.substring(LEGACY_MEDIA_PREFIX.length());
            if (isSafeFileName(candidate)) {
                return ParsedReference.internalFile(candidate);
            }
            return ParsedReference.unsafeReference();
        }
        return ParsedReference.unsafeReference();
    }

    /**
     * Enforces single flat file name inside the quiz media root.
     * Rejects path separators, traversal sequences, URL/query/encoding characters, drive prefixes,
     * leading/trailing whitespace, and control characters.
     */
    public static boolean isSafeFileName(String name) {
        if (name == null || name.isEmpty() || name.length() > MAX_FILE_NAME_LENGTH) {
            return false;
        }
        if (!name.equals(name.trim())) {
            return false;
        }
        if (".".equals(name) || "..".equals(name) || name.contains("..")) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                return false;
            }
            if (c == '/' || c == '\\' || c == ':' || c == '?' || c == '#'
                    || c == '%' || c == '*' || c == '"' || c == '<' || c == '>' || c == '|') {
                return false;
            }
        }
        return true;
    }

    public static Optional<DeclaredFormat> inferFormat(String fileName) {
        if (!isSafeFileName(fileName)) {
            return Optional.empty();
        }
        int dot = fileName.lastIndexOf('.');
        if (dot <= 0 || dot == fileName.length() - 1) {
            return Optional.empty();
        }
        String ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "mp3" -> Optional.of(new DeclaredFormat(MediaValidators.Kind.MP3, QuizMediaKind.AUDIO, "audio/mpeg"));
            case "wav" -> Optional.of(new DeclaredFormat(MediaValidators.Kind.WAV, QuizMediaKind.AUDIO, "audio/wav"));
            case "jpg", "jpeg" -> Optional.of(new DeclaredFormat(MediaValidators.Kind.JPEG, QuizMediaKind.IMAGE, "image/jpeg"));
            case "png" -> Optional.of(new DeclaredFormat(MediaValidators.Kind.PNG, QuizMediaKind.IMAGE, "image/png"));
            case "webp" -> Optional.of(new DeclaredFormat(MediaValidators.Kind.WEBP, QuizMediaKind.IMAGE, "image/webp"));
            default -> Optional.empty();
        };
    }

    public static String verifiedMimeFor(MediaValidators.Kind kind) {
        return switch (kind) {
            case MP3 -> "audio/mpeg";
            case WAV -> "audio/wav";
            case JPEG -> "image/jpeg";
            case PNG -> "image/png";
            case WEBP -> "image/webp";
        };
    }
}
