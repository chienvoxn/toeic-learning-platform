package com.toeic.content.importing.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class Sha256Test {
    @TempDir Path temp;

    @Test
    void hashesEmptyVector() throws Exception {
        assertEquals(new Sha256.Result(0, "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"),
                Sha256.digest(InputStream.nullInputStream()));
    }

    @Test
    void hashesAbcVector() throws Exception {
        assertEquals(new Sha256.Result(3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),
                Sha256.digest(new ByteArrayInputStream("abc".getBytes(StandardCharsets.US_ASCII))));
    }

    @Test
    void hashesStandardMillionAFile() throws Exception {
        Path file = temp.resolve("million-a");
        byte[] chunk = new byte[1000];
        Arrays.fill(chunk, (byte) 'a');
        try (OutputStream output = Files.newOutputStream(file)) {
            for (int i = 0; i < 1000; i++) {
                output.write(chunk);
            }
        }
        try (InputStream input = Files.newInputStream(file)) {
            assertEquals(new Sha256.Result(1_000_000,
                    "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0"), Sha256.digest(input));
        }
    }

    @Test
    void boundsReadOfUnendingStreamAtLimitPlusOne() {
        int limit = 100_000;
        class InfiniteInput extends InputStream {
            int supplied;
            @Override public int read() {
                fail("Expected bounded bulk reads");
                return -1;
            }
            @Override public int read(byte[] target, int offset, int length) {
                assertTrue(length <= 8192);
                supplied += length;
                assertTrue(supplied <= limit + 1);
                return length;
            }
        }
        InfiniteInput input = new InfiniteInput();
        ImportPackageException failure = assertThrows(ImportPackageException.class,
                () -> Sha256.copyAndDigest(input, OutputStream.nullOutputStream(), limit));
        assertEquals(ImportErrorCode.IMPORT_PACKAGE_TOO_LARGE, failure.code());
        assertEquals(limit + 1, input.supplied);
    }
}
