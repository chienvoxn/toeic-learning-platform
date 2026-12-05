package com.toeic.content.importing.adapters;

import com.toeic.content.importing.core.ImportErrorCode;
import com.toeic.content.importing.core.ImportPackageException;
import com.toeic.content.importing.core.Sha256;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.toeic.content.importing.core.ImportErrorCode.*;

/** The provisioned root and its ancestors must be writable only by the service operator. */
public final class StagingStore {
    private static final String PART = "package.zip.part";
    private static final String PACKAGE = "package.zip";
    private static final Object[] LOCKS = IntStream.range(0, 64).mapToObj(i -> new Object()).toArray();

    private final Path root;
    private final long maxPackageBytes;
    private final long minFreeBytes;

    public StagingStore(Path root, long maxPackageBytes, long minFreeBytes) throws ImportPackageException {
        if (maxPackageBytes <= 0 || minFreeBytes < 0) {
            throw new IllegalArgumentException("Invalid staging limits");
        }
        this.root = root.toAbsolutePath().normalize();
        this.maxPackageBytes = maxPackageBytes;
        this.minFreeBytes = minFreeBytes;
        verifyDirectory(this.root, this.root);
    }

    public record StagedPackage(Path path, long bytes, String sha256) {
    }

    public StagedPackage stage(String importId, InputStream input) throws ImportPackageException {
        UUID id = parseId(importId);
        synchronized (LOCKS[id.hashCode() & (LOCKS.length - 1)]) {
            Path directory = root.resolve(id.toString());
            verifyDirectory(root, root);
            try {
                if (Files.getFileStore(root).getUsableSpace() < minFreeBytes) {
                    throw failure(INSUFFICIENT_STORAGE);
                }
                Files.createDirectory(directory);
            } catch (FileAlreadyExistsException exception) {
                throw failure(IMPORT_STAGING_EXISTS);
            } catch (ImportPackageException exception) {
                throw exception;
            } catch (IOException exception) {
                throw failure(IMPORT_STAGING_IO);
            }

            try {
                verifyDirectory(root, directory);
                Path part = directory.resolve(PART);
                Sha256.Result result;
                try (OutputStream output = Files.newOutputStream(part, StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                    result = Sha256.copyAndDigest(input, output, maxPackageBytes);
                } catch (ImportPackageException exception) {
                    if (exception.code() == IMPORT_PACKAGE_TOO_LARGE) {
                        throw failure(IMPORT_PACKAGE_TOO_LARGE);
                    }
                    throw failure(IMPORT_STAGING_IO);
                }
                verifyDirectory(root, directory);
                Path target = directory.resolve(PACKAGE);
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    throw failure(IMPORT_STAGING_EXISTS);
                }
                Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
                return new StagedPackage(target, result.bytes(), result.sha256());
            } catch (ImportPackageException exception) {
                cleanupAfterFailure(directory, exception);
                throw exception;
            } catch (IOException exception) {
                ImportPackageException safeFailure = failure(IMPORT_STAGING_IO);
                cleanupAfterFailure(directory, safeFailure);
                throw safeFailure;
            } catch (RuntimeException exception) {
                ImportPackageException safeFailure = failure(IMPORT_STAGING_IO);
                cleanupAfterFailure(directory, safeFailure);
                throw safeFailure;
            }
        }
    }

    private void cleanupAfterFailure(Path directory, ImportPackageException failure) {
        try {
            remove(root, directory);
        } catch (ImportPackageException cleanup) {
            failure.addSuppressed(cleanup);
        }
    }

    public void delete(String importId) throws ImportPackageException {
        delete(root, parseId(importId));
    }

    public static void delete(Path stagingRoot, UUID importId) throws ImportPackageException {
        Path root = stagingRoot.toAbsolutePath().normalize();
        synchronized (LOCKS[importId.hashCode() & (LOCKS.length - 1)]) {
            remove(root, root.resolve(importId.toString()));
        }
    }

    public Path createCommitSnapshot(String importId) throws IOException {
        Path directory = root.resolve(parseId(importId).toString());
        verifyDirectory(root, root);
        verifyDirectory(root, directory);
        return Files.createTempFile(directory, "commit-", ".zip.tmp");
    }

    private static void remove(Path root, Path directory) throws ImportPackageException {
        verifyDirectory(root, root);
        try {
            BasicFileAttributes attributes = Files.readAttributes(directory, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (attributes.isSymbolicLink()) {
                Files.delete(directory);
                return;
            }
            verifyDirectory(root, directory);
            Files.deleteIfExists(directory.resolve(PART));
            Files.deleteIfExists(directory.resolve(PACKAGE));
            try (var snapshots = Files.newDirectoryStream(directory, "commit-*.zip.tmp")) {
                for (Path snapshot : snapshots) {
                    Files.deleteIfExists(snapshot);
                }
            }
            Files.delete(directory);
        } catch (NoSuchFileException missing) {
            // A deleted import has no staging files.
        } catch (IOException exception) {
            throw failure(IMPORT_STAGING_IO);
        }
    }

    private static void verifyDirectory(Path root, Path directory) throws ImportPackageException {
        try {
            if (!directory.startsWith(root)
                    || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                    || !directory.toRealPath().equals(directory)) {
                throw failure(IMPORT_STAGING_IO);
            }
        } catch (IOException exception) {
            throw failure(IMPORT_STAGING_IO);
        }
    }

    private static UUID parseId(String value) throws ImportPackageException {
        if (value == null || value.length() != 36) {
            throw failure(IMPORT_INVALID_ID);
        }
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) {
                return id;
            }
        } catch (IllegalArgumentException invalid) {
            throw failure(IMPORT_INVALID_ID);
        }
        throw failure(IMPORT_INVALID_ID);
    }

    private static ImportPackageException failure(ImportErrorCode code) {
        return new ImportPackageException(code);
    }
}
