package com.toeic.content.media.core;

import com.toeic.content.media.core.MediaValidators.Reason;

import java.util.zip.CRC32;

final class MediaBytes {
    private final byte[] bytes;

    MediaBytes(byte[] bytes) {
        this.bytes = bytes;
    }

    int size() {
        return bytes.length;
    }

    boolean has(int offset, int length) {
        return offset >= 0 && length >= 0 && offset <= size() - length;
    }

    boolean matches(int offset, String ascii) {
        if (!has(offset, ascii.length())) {
            return false;
        }
        for (int i = 0; i < ascii.length(); i++) {
            if (u8(offset + i) != ascii.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    // Callers check the enclosing field/chunk range before reading fixed-width fields.
    int u8(int offset) {
        return bytes[offset] & 0xff;
    }

    int u16be(int offset) {
        return (u8(offset) << 8) | u8(offset + 1);
    }

    int u16le(int offset) {
        return u8(offset) | (u8(offset + 1) << 8);
    }

    int u24le(int offset) {
        return u16le(offset) | (u8(offset + 2) << 16);
    }

    long u32le(int offset) {
        return u24le(offset) | ((long) u8(offset + 3) << 24);
    }

    long u32be(int offset) {
        return ((long) u16be(offset) << 16) | u16be(offset + 2);
    }

    boolean riffSizeMatches() {
        return has(0, 12) && u32le(4) == size() - 8;
    }

    int riffChunkEnd(int offset, int boundary) {
        require(boundary - offset >= 8, Reason.CHUNK_SIZE);
        long length = u32le(offset + 4);
        long paddedLength = length + (length & 1);
        require(paddedLength <= boundary - offset - 8, Reason.CHUNK_SIZE);
        return offset + 8 + (int) paddedLength;
    }

    boolean crcMatches(CRC32 crc, int offset, int length) {
        crc.reset();
        crc.update(bytes, offset, length);
        return crc.getValue() == u32be(offset + length);
    }

    static void require(boolean condition, Reason reason) {
        if (!condition) {
            throw rejected(reason);
        }
    }

    static Rejection rejected(Reason reason) {
        return new Rejection(reason);
    }

    static final class Rejection extends RuntimeException {
        final Reason reason;

        private Rejection(Reason reason) {
            super(null, null, false, false);
            this.reason = reason;
        }
    }
}
