package com.toeic.vocabulary.core;

public interface AdvisoryLockManager {
    void acquireTransactionAdvisoryLock(String lockKey);
}
