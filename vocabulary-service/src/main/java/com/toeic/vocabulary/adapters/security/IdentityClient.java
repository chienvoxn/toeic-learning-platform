package com.toeic.vocabulary.adapters.security;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class IdentityClient {

    private final TokenService tokens;

    public IdentityClient(TokenService tokens) {
        this.tokens = tokens;
    }

    public void requireLearner(String header) {
        if (!tokens.require(header).hasRole("LEARNER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Learner role required");
        }
    }

    public TokenService.Actor requireStudyActor(String header) {
        TokenService.Actor actor = tokens.require(header);
        if (!actor.hasRole("LEARNER") && !actor.hasRole("TEACHER") && !actor.hasRole("ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Forbidden: User must have LEARNER, TEACHER, or ADMIN role");
        }
        return actor;
    }
}
