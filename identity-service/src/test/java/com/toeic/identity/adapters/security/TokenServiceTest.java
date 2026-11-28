package com.toeic.identity.adapters.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

class TokenServiceTest {
    private static final String SECRET = "test-only-secret-should-be-thirtytwo-characters-long";
    private final ObjectMapper json = new ObjectMapper();
    private final TokenService token = new TokenService(SECRET, json);

    @Test
    void validSignedJwtContainsSubjectAndPermissions() {
        UUID id = UUID.randomUUID();
        String raw = token.issue(id, Set.of("LEARNER"), Set.of("assessment:submit"));
        var actor = token.require("Bearer " + raw);
        assertEquals(id, actor.userId());
        assertTrue(actor.can("assessment:submit"));
        assertFalse(actor.can("content:write"));
    }

    @Test
    void tamperedSignatureRejected() {
        String raw = token.issue(UUID.randomUUID(), Set.of("LEARNER"), Set.of("assessment:submit"));
        String[] parts = raw.split("\\.");
        assertEquals(3, parts.length);

        byte[] originalSigBytes = Base64.getUrlDecoder().decode(parts[2]);
        byte[] tamperedSigBytes = originalSigBytes.clone();
        // Mutate actual signature byte rather than modifying trailing Base64 padding bits
        tamperedSigBytes[0] ^= 0xFF;

        assertFalse(MessageDigest.isEqual(originalSigBytes, tamperedSigBytes),
                "Decoded signature bytes must differ from original signature");

        String tamperedSig = Base64.getUrlEncoder().withoutPadding().encodeToString(tamperedSigBytes);
        String altered = parts[0] + "." + parts[1] + "." + tamperedSig;

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> token.require("Bearer " + altered));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    void tamperedSignatureRejectedAcrossMultipleTokens() {
        for (int i = 0; i < 50; i++) {
            String raw = token.issue(UUID.randomUUID(), Set.of("LEARNER"), Set.of("assessment:submit"));
            String[] parts = raw.split("\\.");
            byte[] originalSigBytes = Base64.getUrlDecoder().decode(parts[2]);
            byte[] tamperedSigBytes = originalSigBytes.clone();
            tamperedSigBytes[tamperedSigBytes.length - 1] ^= 0x55;

            assertFalse(MessageDigest.isEqual(originalSigBytes, tamperedSigBytes));
            String altered = parts[0] + "." + parts[1] + "." +
                    Base64.getUrlEncoder().withoutPadding().encodeToString(tamperedSigBytes);

            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> token.require("Bearer " + altered));
            assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        }
    }

    @Test
    void expiredTokenRejected() throws Exception {
        String h = Base64.getUrlEncoder().withoutPadding().encodeToString(
                json.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        long past = Instant.now().getEpochSecond() - 3600;
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "toeic-identity");
        claims.put("aud", "toeic-services");
        claims.put("sub", UUID.randomUUID().toString());
        claims.put("roles", Set.of("LEARNER"));
        claims.put("permissions", Set.of());
        claims.put("iat", past - 60);
        claims.put("exp", past);
        String b = Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(claims));
        String data = h + "." + b;

        javax.crypto.Mac m = javax.crypto.Mac.getInstance("HmacSHA256");
        m.init(new javax.crypto.spec.SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64.getUrlEncoder().withoutPadding().encodeToString(
                m.doFinal(data.getBytes(StandardCharsets.US_ASCII)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> token.require("Bearer " + data + "." + sig));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    void wrongIssuerOrAudienceRejected() throws Exception {
        String h = Base64.getUrlEncoder().withoutPadding().encodeToString(
                json.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        long now = Instant.now().getEpochSecond();

        // Wrong issuer
        Map<String, Object> wrongIss = new LinkedHashMap<>();
        wrongIss.put("iss", "rogue-identity");
        wrongIss.put("aud", "toeic-services");
        wrongIss.put("sub", UUID.randomUUID().toString());
        wrongIss.put("roles", Set.of("LEARNER"));
        wrongIss.put("permissions", Set.of());
        wrongIss.put("iat", now);
        wrongIss.put("exp", now + 1800);
        String b1 = Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(wrongIss));
        String data1 = h + "." + b1;

        javax.crypto.Mac m = javax.crypto.Mac.getInstance("HmacSHA256");
        m.init(new javax.crypto.spec.SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig1 = Base64.getUrlEncoder().withoutPadding().encodeToString(
                m.doFinal(data1.getBytes(StandardCharsets.US_ASCII)));

        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> token.require("Bearer " + data1 + "." + sig1)).getStatusCode());

        // Wrong audience
        Map<String, Object> wrongAud = new LinkedHashMap<>(wrongIss);
        wrongAud.put("iss", "toeic-identity");
        wrongAud.put("aud", "other-audience");
        String b2 = Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(wrongAud));
        String data2 = h + "." + b2;
        String sig2 = Base64.getUrlEncoder().withoutPadding().encodeToString(
                m.doFinal(data2.getBytes(StandardCharsets.US_ASCII)));

        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> token.require("Bearer " + data2 + "." + sig2)).getStatusCode());
    }

    @Test
    void malformedTokenRejected() {
        assertThrows(ResponseStatusException.class, () -> token.require("Bearer invalid-token"));
        assertThrows(ResponseStatusException.class, () -> token.require("Bearer a.b"));
        assertThrows(ResponseStatusException.class, () -> token.require("Bearer a.b.c.d"));
        assertThrows(ResponseStatusException.class, () -> token.require("Bearer .."));
    }

    @Test
    void missingBearerRejected() {
        assertThrows(ResponseStatusException.class, () -> token.require(null));
        assertThrows(ResponseStatusException.class, () -> token.require(""));
        assertThrows(ResponseStatusException.class, () -> token.require("Basic abc"));
    }
}
