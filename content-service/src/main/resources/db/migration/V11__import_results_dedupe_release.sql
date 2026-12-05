ALTER TABLE import_job_results
    ADD COLUMN title VARCHAR(255) NULL,
    ADD COLUMN last_known_status VARCHAR(32) NULL;

ALTER TABLE import_jobs
    ADD COLUMN dedupe_released_at TIMESTAMPTZ NULL;

DROP INDEX import_jobs_dedupe_uidx;

CREATE UNIQUE INDEX import_jobs_dedupe_uidx
    ON import_jobs (owner_user_id, kind, package_sha256)
    WHERE package_sha256 IS NOT NULL
      AND state IN ('UPLOADED', 'VALIDATING', 'VALIDATED', 'COMMITTING', 'COMMITTED', 'FAILED_COMMIT')
      AND dedupe_released_at IS NULL;
