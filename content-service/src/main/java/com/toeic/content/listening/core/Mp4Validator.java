package com.toeic.content.listening.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;

public final class Mp4Validator {
    private static final Set<String> BRANDS = Set.of(
            "isom", "iso2", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "M4V ");

    public boolean validate(SeekableByteChannel file) throws IOException {
        long length = file.size();
        if (length < 16) {
            throw invalid("BAD_FTYP");
        }
        ByteBuffer header = ByteBuffer.allocate(16);
        read(file, header, 0, 16);
        long ftypSize = Integer.toUnsignedLong(header.getInt());
        if (!fourCc(header).equals("ftyp") || ftypSize < 16 || ftypSize > 1024) {
            throw invalid("BAD_FTYP");
        }
        if (ftypSize > length) {
            throw invalid("TRUNCATED");
        }
        boolean allowed = BRANDS.contains(fourCc(header));
        if (!allowed) {
            ByteBuffer brands = ByteBuffer.allocate((int) ftypSize - 16);
            read(file, brands, 16, brands.capacity());
            while (brands.remaining() >= Integer.BYTES && !allowed) {
                allowed = BRANDS.contains(fourCc(brands));
            }
        }
        if (!allowed) {
            throw invalid("BRAND_NOT_ALLOWED");
        }

        int boxes = 1;
        long firstMoov = -1;
        long firstMdat = -1;
        for (long offset = ftypSize; offset < length; ) {
            if (++boxes > 256) {
                throw invalid("TOO_MANY_BOXES");
            }
            long remaining = length - offset;
            if (remaining < 8) {
                throw invalid("TRUNCATED");
            }
            read(file, header, offset, 8);
            long size = Integer.toUnsignedLong(header.getInt());
            String type = fourCc(header);
            int headerSize = 8;
            if (size == 1) {
                headerSize = 16;
                if (remaining < headerSize) {
                    throw invalid("TRUNCATED");
                }
                read(file, header, offset + 8, 8);
                size = header.getLong();
            } else if (size == 0) {
                size = remaining;
            }
            if (size < headerSize || size > remaining) {
                throw invalid("TRUNCATED");
            }
            if (type.equals("moov") && firstMoov == -1) {
                firstMoov = offset;
            }
            if (type.equals("mdat") && firstMdat == -1) {
                firstMdat = offset;
            }
            offset += size;
        }
        if (firstMoov == -1) {
            throw invalid("NO_MOOV");
        }
        if (firstMdat == -1) {
            throw invalid("NO_MDAT");
        }
        return firstMoov < firstMdat;
    }

    private static String fourCc(ByteBuffer buffer) {
        byte[] bytes = new byte[4];
        buffer.get(bytes);
        return new String(bytes, StandardCharsets.US_ASCII);
    }

    private static void read(SeekableByteChannel file, ByteBuffer target, long offset, int bytes)
            throws IOException {
        file.position(offset);
        target.clear().limit(bytes);
        while (target.hasRemaining()) {
            if (file.read(target) < 0) {
                throw invalid("TRUNCATED");
            }
        }
        target.flip();
    }

    private static ListeningException invalid(String reason) {
        return new ListeningException(415, "INVALID_MP4", "Invalid MP4 structure", Map.of("reason", reason));
    }
}
