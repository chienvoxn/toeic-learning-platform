package com.toeic.content.importing.adapters;

import com.toeic.content.importing.core.ImportErrorCode;
import com.toeic.content.importing.core.ImportPackageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.toeic.content.importing.core.ImportErrorCode.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class StagingStoreTest {
    @TempDir Path temp;
    private final String id = UUID.randomUUID().toString();

    @Test
    void publishesCompletePackageOnlyAfterEofWithExactHashAndByteCount() throws Exception {
        Path root = Files.createDirectory(temp.resolve("staging"));
        Path part = root.resolve(id).resolve("package.zip.part");
        Path target = root.resolve(id).resolve("package.zip");
        InputStream chunked = new InputStream() {
            private int position;
            @Override public int read() throws IOException {
                assertTrue(Files.exists(part));
                assertFalse(Files.exists(target));
                if (position == 3) {
                    assertArrayEquals(new byte[]{'a', 'b', 'c'}, Files.readAllBytes(part));
                    return -1;
                }
                return 'a' + position++;
            }
            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                int next = read();
                if (next == -1) {
                    return -1;
                }
                buffer[offset] = (byte) next;
                return 1;
            }
        };
        StagingStore.StagedPackage staged = new StagingStore(root, 3, 0).stage(id, chunked);
        assertEquals(target, staged.path());
        assertEquals(3, staged.bytes());
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", staged.sha256());
        assertArrayEquals(new byte[]{'a', 'b', 'c'}, Files.readAllBytes(target));
        assertFalse(Files.exists(part));
    }

    @Test
    void overLimitMidStreamStopsReadingAndRemovesPart() throws Exception {
        StagingStore store = store(10);
        class ChunkedInput extends InputStream {
            int read;
            @Override public int read() {
                assertTrue(read < 11, "Consumed beyond the one-byte overflow probe");
                return read++;
            }
            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                if (read == 8) {
                    assertEquals(8, Files.size(temp.resolve(id).resolve("package.zip.part")));
                }
                int count = Math.min(4, length);
                for (int i = 0; i < count; i++) {
                    buffer[offset + i] = (byte) read();
                }
                return count;
            }
        }
        ChunkedInput input = new ChunkedInput();
        assertCode(IMPORT_PACKAGE_TOO_LARGE, () -> store.stage(id, input));
        assertEquals(11, input.read);
        assertFalse(Files.exists(temp.resolve(id)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"..", "../x", "a/b", "a\\b", "", " ", "not-a-uuid",
            "1-1-1-1-1", "00000000-0000-0000-0000-00000000000g"})
    void rejectsInvalidIdsForWritesAndDeletes(String invalid) throws Exception {
        StagingStore store = store(10);
        assertCode(IMPORT_INVALID_ID, () -> store.stage(invalid, input(1)));
        assertCode(IMPORT_INVALID_ID, () -> store.delete(invalid));
        try (var contents = Files.list(temp)) {
            assertEquals(0, contents.count());
        }
    }

    @Test
    void deleteIsIdempotentAndPreservesSiblingOutsideRoot() throws Exception {
        Path root = Files.createDirectory(temp.resolve("staging"));
        Path neighbor = Files.writeString(temp.resolve("neighbor"), "keep");
        StagingStore store = new StagingStore(root, 10, 0);
        store.stage(id, input(1));
        store.delete(id);
        store.delete(id);
        assertFalse(Files.exists(root.resolve(id)));
        assertEquals("keep", Files.readString(neighbor));
    }

    @Test
    void neverOverwritesExistingImport() throws Exception {
        StagingStore store = store(10);
        Path first = store.stage(id, input(1)).path();
        assertCode(IMPORT_STAGING_EXISTS, () -> store.stage(id, input(2)));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(first));
    }

    @Test
    void concurrentWritersCannotOverwriteEachOther() throws Exception {
        StagingStore first = store(10);
        StagingStore second = store(10);
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        InputStream paused = new InputStream() {
            private boolean done;
            @Override public int read() throws IOException {
                if (done) {
                    return -1;
                }
                done = true;
                reading.countDown();
                try {
                    assertTrue(release.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IOException(failure);
                }
                return 1;
            }
        };
        try (var workers = Executors.newFixedThreadPool(2)) {
            var writing = workers.submit(() -> first.stage(id, paused));
            try {
                assertTrue(reading.await(10, TimeUnit.SECONDS));
                var duplicate = workers.submit(() ->
                        assertCode(IMPORT_STAGING_EXISTS, () -> second.stage(id, input(2))));
                release.countDown();
                Path path = writing.get(10, TimeUnit.SECONDS).path();
                duplicate.get(10, TimeUnit.SECONDS);
                assertArrayEquals(new byte[]{1}, Files.readAllBytes(path));
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void inputFailureAfterWriteRemovesPartAndSuppressesInternalDetails() throws Exception {
        StagingStore store = store(10);
        InputStream broken = new InputStream() {
            private boolean first = true;
            @Override public int read() throws IOException {
                if (first) {
                    first = false;
                    return 7;
                }
                assertEquals(1, Files.size(temp.resolve(id).resolve("package.zip.part")));
                throw new IOException("private input and " + temp);
            }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                bytes[offset] = (byte) read();
                return 1;
            }
        };
        ImportPackageException failure = assertCode(IMPORT_STAGING_IO, () -> store.stage(id, broken));
        assertEquals(IMPORT_STAGING_IO.message(), failure.getMessage());
        assertNull(failure.getCause());
        assertFalse(Files.exists(temp.resolve(id)));
    }

    @Test
    void insufficientStorageRejectsBeforeReadingOrCreatingDirectory() throws Exception {
        StagingStore store = new StagingStore(temp, 10, Long.MAX_VALUE);
        InputStream unread = new InputStream() {
            @Override public int read() {
                return fail("Upload must not be read");
            }
        };
        assertCode(INSUFFICIENT_STORAGE, () -> store.stage(id, unread));
        assertFalse(Files.exists(temp.resolve(id)));
    }

    @Test
    void rejectsSymlinkRootAndSymlinkAncestor() throws Exception {
        Path real = Files.createDirectory(temp.resolve("real"));
        Files.createDirectory(real.resolve("staging"));
        Path link = symlink(temp.resolve("alias"), real);
        assertCode(IMPORT_STAGING_IO, () -> new StagingStore(link, 10, 0));
        assertCode(IMPORT_STAGING_IO, () -> new StagingStore(link.resolve("staging"), 10, 0));
    }

    @Test
    void deleteUnlinksImportSymlinkWithoutTouchingTarget() throws Exception {
        Path root = Files.createDirectory(temp.resolve("staging"));
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Path neighbor = Files.writeString(outside.resolve("package.zip"), "keep");
        Path link = symlink(root.resolve(id), outside);
        StagingStore store = new StagingStore(root, 10, 0);
        assertCode(IMPORT_STAGING_EXISTS, () -> store.stage(id, input(1)));
        store.delete(id);
        store.delete(id);
        assertFalse(Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertEquals("keep", Files.readString(neighbor));
    }

    private StagingStore store(long limit) throws ImportPackageException {
        return new StagingStore(temp, limit, 0);
    }

    private static Path symlink(Path link, Path target) throws IOException {
        try {
            return Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException failure) {
            assumeTrue(System.getProperty("os.name").startsWith("Windows"),
                    "Symlinks are required on Linux CI");
            assumeTrue(false, "Windows host cannot create symlinks: " + failure.getClass().getSimpleName());
            return link;
        }
    }

    private static ByteArrayInputStream input(int value) {
        return new ByteArrayInputStream(new byte[]{(byte) value});
    }

    private static ImportPackageException assertCode(ImportErrorCode code,
            org.junit.jupiter.api.function.Executable action) {
        ImportPackageException failure = assertThrows(ImportPackageException.class, action);
        assertEquals(code, failure.code());
        return failure;
    }
}
