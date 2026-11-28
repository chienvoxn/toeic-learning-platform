package com.toeic.vocabulary.adapters.security;

import static org.junit.jupiter.api.Assertions.*;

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
        Random random = new Random(42);

        for (int i = 0; i < 50; i++) {
            char[] sigChars = parts[2].toCharArray();
            int idx = random.nextInt(sigChars.length);
            sigChars[idx] = (sigChars[idx] == 'A') ? 'B' : 'A';
            String tampered = parts[0] + "." + parts[1] + "." + new String(sigChars);

            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> tokenService.require("Bearer " + tampered));
            assertEquals(401, ex.getStatusCode().value());
        }
    }
}
