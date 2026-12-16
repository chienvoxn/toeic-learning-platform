package com.toeic.vocabulary.core;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.UUID;

public record ReviewCompletedEvent(UUID eventId, String type, int schemaVersion, Instant occurredAt,
                                   UUID learnerId, String activityKey, Payload payload) {
    public static final String TYPE = "vocab.review.completed.v1";
    public static final String ROUTING_KEY = "vocabulary.review.completed";
    private static final UUID NAMESPACE = UUID.fromString("37e35ebd-245b-446f-975d-1a4e1f8f8e66");

    public record Payload(UUID cardId, UUID deckId, boolean wasNew, boolean wasDue, UUID reviewId) {}

    public static ReviewCompletedEvent from(ReviewLog review, boolean wasNew) {
        String key = "vocab.review:%s:%s:%s".formatted(review.getLearnerId(), review.getCardId(), review.getVersion());
        return new ReviewCompletedEvent(eventIdFor(key), TYPE, 1, review.getReviewedAt(), review.getLearnerId(),
                key, new Payload(review.getCardId(), review.getDeckId(), wasNew, true, review.getReviewId()));
    }

    static UUID eventIdFor(String key) {
        ByteBuffer namespace = ByteBuffer.allocate(16)
                .putLong(NAMESPACE.getMostSignificantBits()).putLong(NAMESPACE.getLeastSignificantBits());
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(namespace.array());
            byte[] hash = sha1.digest(key.getBytes(StandardCharsets.UTF_8));
            hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
            hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
            ByteBuffer bytes = ByteBuffer.wrap(hash);
            return new UUID(bytes.getLong(), bytes.getLong());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("UUIDv5 requires SHA-1", ex);
        }
    }
}
