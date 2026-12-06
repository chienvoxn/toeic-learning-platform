package com.toeic.content.media.service;

import com.toeic.content.media.core.LegacyMediaReferenceParser;
import com.toeic.content.media.core.LegacyMediaReferenceParser.DeclaredFormat;
import com.toeic.content.media.core.MediaValidators;
import com.toeic.content.media.core.QuizMediaKind;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Strictly read-only, path-confined, bounded file inspector for legacy quiz media files on disk.
 * Never creates, modifies, or deletes any file.
 */
final class LegacyMediaInspector {
    private static final int BUFFER_SIZE = 8192;

    private LegacyMediaInspector() {}

    record DiskScan(Set<String> safeFileNames, int unsafeDiskEntryCount, boolean directoryMissing) {}

    enum Outcome {
        VALID,
        MISSING_ON_DISK,
        INVALID_STRUCTURE
    }

    record ReferencedInspection(
            Outcome outcome,
            QuizMediaKind kind,
            String declaredMime,
            String verifiedMime,
            String sha256,
            Long sizeBytes,
            String detailCode
    ) {}

    record UnreferencedInspection(
            QuizMediaKind kind,
            String declaredMime,
            String sha256,
            Long sizeBytes
    ) {}

    static DiskScan scanFlatDirectory(Path mediaStorageDir) {
        if (mediaStorageDir == null || !Files.isDirectory(mediaStorageDir, LinkOption.NOFOLLOW_LINKS)) {
            return new DiskScan(Set.of(), 0, true);
        }
        Path normalizedRoot = mediaStorageDir.toAbsolutePath().normalize();
        Set<String> safeNames = new TreeSet<>();
        int unsafeEntries = 0;
        try (Stream<Path> entries = Files.list(normalizedRoot)) {
            for (Path entry : entries.toList()) {
                if (Files.isSymbolicLink(entry) || !Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    unsafeEntries++;
                    continue;
                }
                Path fileNamePath = entry.getFileName();
                if (fileNamePath == null) {
                    unsafeEntries++;
                    continue;
                }
                String fileName = fileNamePath.toString();
                if (!LegacyMediaReferenceParser.isSafeFileName(fileName)) {
                    unsafeEntries++;
                    continue;
                }
                Path normalizedEntry = entry.toAbsolutePath().normalize();
                if (!normalizedRoot.equals(normalizedEntry.getParent())) {
                    unsafeEntries++;
                    continue;
                }
                safeNames.add(fileName);
            }
        } catch (IOException ex) {
            return new DiskScan(Set.of(), unsafeEntries, true);
        }
        return new DiskScan(safeNames, unsafeEntries, false);
    }

    static ReferencedInspection inspectReferencedFile(
            Path mediaStorageDir,
            String fileName,
            Set<QuizMediaKind> referencedRoles,
            MediaValidators.Limits limits) {
        if (!LegacyMediaReferenceParser.isSafeFileName(fileName)) {
            return new ReferencedInspection(
                    Outcome.INVALID_STRUCTURE, null, null, null, null, null, "UNSAFE_FILE_NAME");
        }

        Optional<DeclaredFormat> declaredOpt = LegacyMediaReferenceParser.inferFormat(fileName);
        String declaredMime = declaredOpt.map(DeclaredFormat::declaredMime).orElse(null);

        Optional<Path> safePathOpt = resolveConfinedRegularFile(mediaStorageDir, fileName);

        // Role conflict (e.g. same file referenced in both audio_url and image_url)
        if (referencedRoles == null || referencedRoles.size() != 1) {
            DigestMetadata meta = safePathOpt.map(p -> digestBoundedStreaming(p, limits.maxBytes())).orElse(DigestMetadata.EMPTY);
            return new ReferencedInspection(
                    Outcome.INVALID_STRUCTURE, null, declaredMime, null, meta.sha256(), meta.sizeBytes(), "CONFLICTING_ROLES");
        }
        QuizMediaKind expectedRole = referencedRoles.iterator().next();

        if (declaredOpt.isEmpty()) {
            DigestMetadata meta = safePathOpt.map(p -> digestBoundedStreaming(p, limits.maxBytes())).orElse(DigestMetadata.EMPTY);
            return new ReferencedInspection(
                    Outcome.INVALID_STRUCTURE, null, null, null, meta.sha256(), meta.sizeBytes(), "UNSUPPORTED_EXTENSION");
        }

        DeclaredFormat declared = declaredOpt.get();
        if (declared.mediaKind() != expectedRole) {
            DigestMetadata meta = safePathOpt.map(p -> digestBoundedStreaming(p, limits.maxBytes())).orElse(DigestMetadata.EMPTY);
            return new ReferencedInspection(
                    Outcome.INVALID_STRUCTURE, null, declared.declaredMime(), null, meta.sha256(), meta.sizeBytes(), "ROLE_FORMAT_MISMATCH");
        }

        if (safePathOpt.isEmpty()) {
            return new ReferencedInspection(
                    Outcome.MISSING_ON_DISK, expectedRole, declared.declaredMime(), null, null, null, "FILE_MISSING");
        }

        Path target = safePathOpt.get();
        long reportedSize;
        try {
            reportedSize = Files.size(target);
        } catch (IOException ex) {
            return new ReferencedInspection(
                    Outcome.INVALID_STRUCTURE, expectedRole, declared.declaredMime(), null, null, null, "INPUT_READ");
        }

        if (reportedSize > limits.maxBytes()) {
            return new ReferencedInspection(
                    Outcome.INVALID_STRUCTURE, expectedRole, declared.declaredMime(), null, null, reportedSize, "INPUT_TOO_LARGE");
        }

        BoundedBytes read = readBoundedWithSha256(target, limits.maxBytes());
        if (read.tooLarge()) {
            return new ReferencedInspection(
                    Outcome.INVALID_STRUCTURE, expectedRole, declared.declaredMime(), null, null, reportedSize, "INPUT_TOO_LARGE");
        }
        if (read.ioError()) {
            return new ReferencedInspection(
                    Outcome.INVALID_STRUCTURE, expectedRole, declared.declaredMime(), null, null, reportedSize, "INPUT_READ");
        }
        if (read.bytes().length == 0) {
            return new ReferencedInspection(
                    Outcome.INVALID_STRUCTURE, expectedRole, declared.declaredMime(), null, read.sha256(), 0L, "EMPTY_FILE");
        }

        MediaValidators.Result validation = MediaValidators.validate(declared.validatorKind(), read.bytes(), limits);
        if (validation.valid()
                && validation.detectedType() != null
                && QuizMediaKind.fromValidatorKind(validation.detectedType()) == expectedRole) {
            String verifiedMime = LegacyMediaReferenceParser.verifiedMimeFor(validation.detectedType());
            return new ReferencedInspection(
                    Outcome.VALID,
                    expectedRole,
                    declared.declaredMime(),
                    verifiedMime,
                    read.sha256(),
                    (long) read.bytes().length,
                    "OK");
        }

        String detail = validation.reasonCode() != null ? validation.reasonCode().name() : "MEDIA_INVALID";
        return new ReferencedInspection(
                Outcome.INVALID_STRUCTURE,
                expectedRole,
                declared.declaredMime(),
                null,
                read.sha256(),
                (long) read.bytes().length,
                detail);
    }

    static UnreferencedInspection inspectUnreferencedFile(Path mediaStorageDir, String fileName, int maxBytes) {
        Optional<DeclaredFormat> declaredOpt = LegacyMediaReferenceParser.inferFormat(fileName);
        QuizMediaKind kind = declaredOpt.map(DeclaredFormat::mediaKind).orElse(null);
        String declaredMime = declaredOpt.map(DeclaredFormat::declaredMime).orElse(null);
        Optional<Path> safePathOpt = resolveConfinedRegularFile(mediaStorageDir, fileName);
        if (safePathOpt.isEmpty()) {
            return new UnreferencedInspection(kind, declaredMime, null, null);
        }
        DigestMetadata meta = digestBoundedStreaming(safePathOpt.get(), maxBytes);
        return new UnreferencedInspection(kind, declaredMime, meta.sha256(), meta.sizeBytes());
    }

    private static Optional<Path> resolveConfinedRegularFile(Path mediaStorageDir, String fileName) {
        if (mediaStorageDir == null || !LegacyMediaReferenceParser.isSafeFileName(fileName)) {
            return Optional.empty();
        }
        Path normalizedRoot = mediaStorageDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalizedRoot, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        Path candidate = normalizedRoot.resolve(fileName).normalize();
        if (!normalizedRoot.equals(candidate.getParent())) {
            return Optional.empty();
        }
        if (Files.isSymbolicLink(candidate) || !Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        try {
            Path realRoot = normalizedRoot.toRealPath();
            Path realCandidate = candidate.toRealPath();
            if (!realRoot.equals(realCandidate.getParent())) {
                return Optional.empty();
            }
            return Optional.of(realCandidate);
        } catch (IOException ex) {
            return Optional.empty();
        }
    }

    private record DigestMetadata(Long sizeBytes, String sha256) {
        static final DigestMetadata EMPTY = new DigestMetadata(null, null);
    }

    private static DigestMetadata digestBoundedStreaming(Path file, int maxBytes) {
        long size;
        try {
            size = Files.size(file);
        } catch (IOException ex) {
            return DigestMetadata.EMPTY;
        }
        if (size > maxBytes) {
            return new DigestMetadata(size, null);
        }
        MessageDigest md = sha256Digest();
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0;
        try (InputStream in = Files.newInputStream(file)) {
            while (true) {
                int read = in.read(buffer);
                if (read == -1) {
                    return new DigestMetadata(total, HexFormat.of().formatHex(md.digest()));
                }
                total += read;
                if (total > maxBytes) {
                    return new DigestMetadata(size, null);
                }
                md.update(buffer, 0, read);
            }
        } catch (IOException ex) {
            return new DigestMetadata(size, null);
        }
    }

    private record BoundedBytes(byte[] bytes, String sha256, boolean tooLarge, boolean ioError) {}

    private static BoundedBytes readBoundedWithSha256(Path file, int maxBytes) {
        MessageDigest md = sha256Digest();
        byte[] buffer = new byte[BUFFER_SIZE];
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(BUFFER_SIZE, maxBytes));
        int remaining = maxBytes + 1;
        try (InputStream in = Files.newInputStream(file)) {
            while (remaining > 0) {
                int toRead = Math.min(buffer.length, remaining);
                int read = in.read(buffer, 0, toRead);
                if (read == -1) {
                    return new BoundedBytes(out.toByteArray(), HexFormat.of().formatHex(md.digest()), false, false);
                }
                remaining -= read;
                if (remaining == 0) {
                    return new BoundedBytes(null, null, true, false);
                }
                out.write(buffer, 0, read);
                md.update(buffer, 0, read);
            }
            return new BoundedBytes(null, null, true, false);
        } catch (IOException ex) {
            return new BoundedBytes(null, null, false, true);
        }
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
