package com.toeic.vocabulary.data.persistence;

import com.toeic.vocabulary.core.AdvisoryLockManager;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;

@Component
public class PostgresAdvisoryLockAdapter implements AdvisoryLockManager {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void acquireTransactionAdvisoryLock(String lockKey) {
        // Obtains a 64-bit transaction-level advisory lock on PostgreSQL using the current connection.
        // Automatically released at transaction commit or rollback.
        entityManager.createNativeQuery("SELECT pg_advisory_xact_lock(('x' || substr(md5(?1), 1, 16))::bit(64)::bigint)")
                .setParameter(1, lockKey)
                .getSingleResult();
    }
}
