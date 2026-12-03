package com.toeic.content.importing.converter.a1;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.LongSupplier;

final class AnswerShuffle {
    static final String ALGORITHM = "fy-sha256-v1";
    static final String SEED_VERSION = "v1";

    private AnswerShuffle() {}

    static List<Integer> permutation(String sourceItemId) {
        MessageDigest digest = sha256();
        byte[] key = digest.digest(("toeic-shuffle/v1|" + sourceItemId).getBytes(StandardCharsets.UTF_8));
        ByteBuffer seed = ByteBuffer.allocate(key.length + Integer.BYTES).put(key);
        LongSupplier stream = new LongSupplier() {
            private int counter;
            private ByteBuffer block = ByteBuffer.allocate(0);

            @Override
            public long getAsLong() {
                if (!block.hasRemaining()) {
                    seed.putInt(key.length, counter++);
                    block = ByteBuffer.wrap(digest.digest(seed.array()));
                }
                return Integer.toUnsignedLong(block.getInt());
            }
        };
        List<Integer> order = new ArrayList<>(List.of(0, 1, 2, 3));
        for (int i = order.size() - 1; i > 0; i--) {
            Collections.swap(order, i, rand(i + 1, stream));
        }
        return List.copyOf(order);
    }

    static int rand(int n, LongSupplier stream) {
        long limit = ((1L << 32) / n) * n;
        long value;
        do {
            value = stream.getAsLong();
        } while (value >= limit);
        return (int) (value % n);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
