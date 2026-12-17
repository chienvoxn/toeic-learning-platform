package com.toeic.assessment.data.persistence;

import com.toeic.assessment.core.Attempt;
import com.toeic.assessment.core.AttemptStore;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persistence adapter: translates AttemptStore operations to Spring Data JPA. */
@Repository
class JpaAttemptStore implements AttemptStore {
    private final AttemptRepo repository;

    private final JdbcTemplate jdbc;

    JpaAttemptStore(AttemptRepo repository, JdbcTemplate jdbc) {
        this.repository = repository;
        this.jdbc = jdbc;
    }

    @Override
    public void lockStart(UUID userId, UUID key) {
        // Serialize retries until the quota and attempt transaction commits or rolls back.
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {
            rs.next();
            return null;
        }, userId + ":" + key);
    }

    @Override
    public Optional<Attempt> findByUserIdAndIdempotencyKey(UUID userId, UUID key) {
        return repository.findByUserIdAndIdempotencyKey(userId, key);
    }

    @Override
    public Attempt save(Attempt attempt) {
        return repository.save(attempt);
    }

    @Override
    public Optional<Attempt> findById(UUID attemptId) {
        return repository.findById(attemptId);
    }

    @Override
    public Optional<Attempt> lockOwn(UUID attemptId, UUID userId) {
        return repository.lockOwn(attemptId, userId);
    }

    @Override
    public List<Attempt> findByUserIdOrderByCreatedAtDesc(UUID userId) {
        return repository.findByUserIdOrderByCreatedAtDesc(userId);
    }
}
