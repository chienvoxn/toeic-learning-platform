package com.toeic.content.listening;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

final class ListeningTestFixtures {
    private ListeningTestFixtures() {}

    static String signingKey() {
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }

    static byte[] mp4(int size) {
        ByteBuffer file = ByteBuffer.allocate(size);
        box(file, 16, "ftyp");
        file.put("isom".getBytes(StandardCharsets.US_ASCII)).putInt(0);
        box(file, 8, "moov");
        box(file, size - 24, "mdat");
        return file.array();
    }

    static void box(ByteBuffer target, int size, String type) {
        target.putInt(size).put(type.getBytes(StandardCharsets.US_ASCII));
    }

    static final class TestClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-30T00:00:00Z"));

        void advance(Duration interval) {
            now.updateAndGet(instant -> instant.plus(interval));
        }

        @Override
        public Instant instant() {
            return now.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            if (!ZoneOffset.UTC.equals(zone)) {
                throw new UnsupportedOperationException("Test clock uses UTC");
            }
            return this;
        }
    }
}
