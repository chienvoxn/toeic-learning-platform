CREATE TABLE import_jobs (
    import_id UUID PRIMARY KEY,
    kind TEXT NOT NULL CHECK (kind IN ('EXAM', 'LESSON')),
    owner_user_id UUID NOT NULL,
    state TEXT NOT NULL CHECK (state IN (
        'UPLOADING', 'UPLOADED', 'DUPLICATE', 'FAILED',
        'VALIDATING', 'VALIDATED', 'REJECTED', 'EXPIRED',
        'COMMITTING', 'COMMITTED', 'FAILED_COMMIT', 'CANCELLED'
    )),
    package_sha256 CHAR(64) NULL CHECK (package_sha256 IS NULL OR package_sha256 ~ '^[0-9a-f]{64}$'),
    package_bytes BIGINT NULL CHECK (package_bytes IS NULL OR package_bytes >= 0),
    schema_version TEXT NULL,
    report_json JSONB NULL,
    fence_token BIGINT NOT NULL DEFAULT 0,
    lease_expires_at TIMESTAMPTZ NULL,
    duplicate_of UUID NULL REFERENCES import_jobs(import_id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT import_jobs_package_required_chk CHECK (
        state NOT IN ('UPLOADED', 'VALIDATING', 'VALIDATED', 'REJECTED', 'COMMITTING', 'COMMITTED',
                      'FAILED_COMMIT', 'CANCELLED')
        OR (package_sha256 IS NOT NULL AND package_bytes IS NOT NULL)
    ),
    CONSTRAINT import_jobs_duplicate_required_chk CHECK (
        state <> 'DUPLICATE' OR (duplicate_of IS NOT NULL AND duplicate_of <> import_id)
    ),
    CONSTRAINT import_jobs_commit_lease_required_chk CHECK (
        state <> 'COMMITTING' OR (fence_token > 0 AND lease_expires_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX import_jobs_active_owner_uidx
    ON import_jobs (owner_user_id)
    WHERE state IN ('UPLOADING', 'UPLOADED', 'VALIDATING', 'COMMITTING');

CREATE UNIQUE INDEX import_jobs_dedupe_uidx
    ON import_jobs (owner_user_id, kind, package_sha256)
    WHERE package_sha256 IS NOT NULL
      AND state IN ('UPLOADED', 'VALIDATING', 'VALIDATED', 'COMMITTING', 'COMMITTED', 'FAILED_COMMIT');

-- Supports sweeper expiry scans without scanning terminal jobs
CREATE INDEX import_jobs_expires_at_idx
    ON import_jobs (expires_at)
    WHERE state IN ('UPLOADING', 'UPLOADED', 'VALIDATING', 'VALIDATED', 'COMMITTING', 'FAILED_COMMIT');

CREATE TABLE import_job_results (
    import_id UUID NOT NULL REFERENCES import_jobs(import_id),
    position INT NOT NULL CHECK (position >= 0),
    result_kind TEXT NOT NULL CHECK (result_kind IN ('QUIZ', 'LESSON')),
    result_id UUID NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('ACTIVE', 'DELETED')),
    PRIMARY KEY (import_id, position)
);

CREATE TABLE import_media_ledger (
    import_id UUID NOT NULL REFERENCES import_jobs(import_id),
    ref TEXT NOT NULL,
    sha256 CHAR(64) NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    final_name TEXT NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('PLANNED', 'MOVED', 'REFERENCED', 'ABANDONED')),
    fence_token BIGINT NOT NULL,
    CONSTRAINT import_media_ledger_import_ref_key UNIQUE (import_id, ref)
);

CREATE TABLE import_slots (
    slot_id INT PRIMARY KEY CHECK (slot_id >= 1),
    import_id UUID NULL REFERENCES import_jobs(import_id)
);

CREATE UNIQUE INDEX import_slots_import_uidx
    ON import_slots (import_id)
    WHERE import_id IS NOT NULL;
