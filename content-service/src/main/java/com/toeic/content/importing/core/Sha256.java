package com.toeic.content.importing.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class Sha256 {
    public static final long DEFAULT_MAX_PACKAGE_BYTES = 20L * 1024 * 1024;
    private static final int BUFFER_SIZE = 8192;

    private Sha256() {
    }

    public record Result(long bytes, String sha256) {
    }

    public static Result digest(InputStream input) throws IOException {
        return copyAndDigest(input, OutputStream.nullOutputStream(), Long.MAX_VALUE);
    }

    /** Neither stream is closed. A result is returned only after EOF. */
    public static Result copyAndDigest(InputStream input, OutputStream output, long maxBytes)
            throws IOException {
        if (maxBytes < 0) {
            throw new IllegalArgumentException("Negative byte limit");
        }
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
        byte[] buffer = new byte[BUFFER_SIZE];
        long bytes = 0;
        while (true) {
            long remaining = maxBytes - bytes;
            int request = remaining < buffer.length ? (int) remaining + 1 : buffer.length;
            int read = input.read(buffer, 0, request);
            if (read == -1) {
                return new Result(bytes, HexFormat.of().formatHex(digest.digest()));
            }
            if (read == 0) {
                int next = input.read();
                if (next == -1) {
                    return new Result(bytes, HexFormat.of().formatHex(digest.digest()));
                }
                buffer[0] = (byte) next;
                read = 1;
            }
            if (read > remaining) {
                throw new ImportPackageException(ImportErrorCode.IMPORT_PACKAGE_TOO_LARGE);
            }
            output.write(buffer, 0, read);
            digest.update(buffer, 0, read);
            bytes += read;
        }
    }
}
