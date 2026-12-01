package com.toeic.content.listening.adapters;

import com.toeic.content.listening.core.ListeningException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.ObjectMapper;

public final class PlaybackToken {
    static final String PREVIEW = "PREVIEW_UNATTACHED";
    static final String PUBLISHED = "PUBLISHED";
    public static final String PREVIEW_DRAFT = "PREVIEW_DRAFT";
    private static final Base64.Encoder ENCODE = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODE = Base64.getUrlDecoder();
    private final SecretKeySpec key;
    private final ObjectMapper json;
    private final Clock clock;
    private final Duration ttl;

    public PlaybackToken(String secret, ObjectMapper json, Clock clock, Duration ttl) {
        String normalized = secret == null ? "" : secret.strip().toLowerCase(Locale.ROOT);
        if (secret == null || secret.codePointCount(0, secret.length()) < 32 || normalized.isEmpty()
                || normalized.startsWith("${") || normalized.startsWith("<")
                || normalized.matches("(?:change[-_ ]?me|replace[-_ ]?me|your[-_ ]|placeholder).*")) {
            throw new IllegalArgumentException("LISTENING_MEDIA_SIGNING_KEY must be a non-placeholder key of at least 32 characters");
        }
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.json = json;
        this.clock = clock;
        this.ttl = ttl;
    }

    public record Claims(UUID mid, UUID lid, String kind, UUID sub, long iat, long exp, UUID jti) {}
    public record Credential(String value, Instant issuedAt, Instant expiresAt) {
        @Override
        public String toString() {
            return "Playback credential";
        }
    }

    public Credential issue(UUID mediaId, UUID owner) {
        return issue(mediaId, null, PREVIEW, owner);
    }

    public Credential issuePublished(UUID mediaId, UUID lessonId, UUID owner) {
        return issue(mediaId, java.util.Objects.requireNonNull(lessonId), PUBLISHED, owner);
    }

    public Credential issueDraftPreview(UUID mediaId, UUID lessonId, UUID owner) {
        return issue(mediaId, java.util.Objects.requireNonNull(lessonId), PREVIEW_DRAFT, owner);
    }

    private Credential issue(UUID mediaId, UUID lessonId, String kind, UUID owner) {
        long now = clock.instant().getEpochSecond();
        long expiration = now + ttl.toSeconds();
        Claims claims = new Claims(mediaId, lessonId, kind, owner, now, expiration, UUID.randomUUID());
        String payload = "v1." + ENCODE.encodeToString(json.writeValueAsBytes(claims));
        return new Credential(payload + "." + ENCODE.encodeToString(mac(payload)),
                Instant.ofEpochSecond(now), Instant.ofEpochSecond(expiration));
    }

    public Claims require(String credential, UUID mediaId) {
        if (credential == null || credential.length() > 1024) {
            throw invalid();
        }
        Claims claims;
        try {
            String[] parts = credential.split("\\.", -1);
            if (parts.length != 3 || !parts[0].equals("v1")) {
                throw invalid();
            }
            byte[] signature = DECODE.decode(parts[2]);
            if (!ENCODE.encodeToString(signature).equals(parts[2])
                    || !MessageDigest.isEqual(mac(parts[0] + "." + parts[1]), signature)) {
                throw invalid();
            }
            claims = json.readValue(DECODE.decode(parts[1]), Claims.class);
        } catch (RuntimeException e) {
            throw invalid();
        }
        long now = clock.instant().getEpochSecond();
        if (claims == null || !mediaId.equals(claims.mid())
                || !(claims.lid() == null ? PREVIEW.equals(claims.kind())
                        : PUBLISHED.equals(claims.kind()) || PREVIEW_DRAFT.equals(claims.kind()))
                || claims.sub() == null || claims.jti() == null || claims.iat() > now || claims.exp() <= claims.iat()) {
            throw invalid();
        }
        if (now >= claims.exp()) {
            throw new ListeningException(401, "PLAYBACK_EXPIRED", "Playback credential has expired");
        }
        return claims;
    }

    private byte[] mac(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(text.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 support is required");
        }
    }

    public static ListeningException invalid() {
        return new ListeningException(401, "PLAYBACK_CREDENTIAL_INVALID", "Playback credential is invalid");
    }
}
