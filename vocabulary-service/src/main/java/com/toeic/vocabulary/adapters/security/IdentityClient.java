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

    public TokenService.Actor requireLearner(String header) {
        TokenService.Actor actor = tokens.require(header);
        if (!actor.hasRole("LEARNER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Learner role required");
        }
        return actor;
    }

    public TokenService.Actor requireStudyActor(String header) {
        TokenService.Actor actor = tokens.require(header);
        if (!actor.hasRole("LEARNER") && !actor.hasRole("TEACHER") && !actor.hasRole("ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Forbidden: User must have LEARNER, TEACHER, or ADMIN role");
        }
        return actor;
    }
}
