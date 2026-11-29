package com.toeic.vocabulary.adapters.security;

import static org.junit.jupiter.api.Assertions.*;

import java.security.MessageDigest;
import java.util.Base64;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class TokenServiceTest {

    private TokenService tokenService;
    private final String secret = "0123456789abcdef0123456789abcdef"; // 32 chars
    private final UUID userId = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @BeforeEach
    void setUp() {
        tokenService = new TokenService(secret, new ObjectMapper());
    }

    @Test
    @DisplayName("Valid token issues and decodes correct Actor")
    void issueAndRequireSuccess() {
        String token = tokenService.issue(userId, "LEARNER");
        assertNotNull(token);

        TokenService.Actor actor = tokenService.require("Bearer " + token);
        assertEquals(userId, actor.userId());
        assertTrue(actor.hasRole("LEARNER"));
        assertFalse(actor.hasRole("ADMIN"));
    }

    @Test
    @DisplayName("Missing Bearer prefix throws 401 ResponseStatusException")
    void missingBearerThrows401() {
        String token = tokenService.issue(userId, "LEARNER");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> tokenService.require(token));
        assertEquals(401, ex.getStatusCode().value());
    }

    @Test
    @DisplayName("Tampered signature is strictly rejected across 50 iterations")
    void tamperedTokenRejected() {
        String token = tokenService.issue(userId, "LEARNER");
        String[] parts = token.split("\\.");

        byte[] originalSigBytes = Base64.getUrlDecoder().decode(parts[2]);
        for (int i = 0; i < 50; i++) {
            byte[] tamperedSigBytes = originalSigBytes.clone();
            tamperedSigBytes[i % tamperedSigBytes.length] ^= 0x55;

            assertFalse(MessageDigest.isEqual(originalSigBytes, tamperedSigBytes));
            String altered = parts[0] + "." + parts[1] + "."
                    + Base64.getUrlEncoder().withoutPadding().encodeToString(tamperedSigBytes);

            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> tokenService.require("Bearer " + altered));
            assertEquals(401, ex.getStatusCode().value());
        }
    }
}
