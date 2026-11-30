CREATE TABLE listening_media (
  media_id            UUID PRIMARY KEY,
  owner_user_id       UUID NOT NULL,
  status              VARCHAR(12) NOT NULL
      CHECK (status IN ('RESERVED','UPLOADING','READY','REJECTED','EXPIRED','DELETED')),
  declared_size_bytes BIGINT NOT NULL CHECK (declared_size_bytes > 0),
  size_bytes          BIGINT CHECK (size_bytes > 0),
  sha256              CHAR(64),
  original_name       VARCHAR(255) NOT NULL,
  storage_key         VARCHAR(64)  NOT NULL UNIQUE,
  faststart           BOOLEAN,
  reject_reason       VARCHAR(24),
  created_at          TIMESTAMPTZ NOT NULL,
  updated_at          TIMESTAMPTZ NOT NULL,
  expires_at          TIMESTAMPTZ NOT NULL,
  heartbeat_at        TIMESTAMPTZ,
  deleted_at          TIMESTAMPTZ,
  purged_at           TIMESTAMPTZ,
  purge_attempts      INTEGER NOT NULL DEFAULT 0 CHECK (purge_attempts >= 0),
  purge_error         VARCHAR(120)
);
CREATE INDEX ix_listening_media_owner ON listening_media(owner_user_id, status);
CREATE INDEX ix_listening_media_sweep ON listening_media(status, updated_at) WHERE purged_at IS NULL;

CREATE TABLE listening_user_usage (
  user_id                  UUID PRIMARY KEY,
  video_count              INTEGER NOT NULL DEFAULT 0 CHECK (video_count >= 0),
  used_bytes               BIGINT  NOT NULL DEFAULT 0 CHECK (used_bytes >= 0),
  max_videos_override      INTEGER CHECK (max_videos_override >= 0),
  max_file_bytes_override  BIGINT  CHECK (max_file_bytes_override > 0),
  max_total_bytes_override BIGINT  CHECK (max_total_bytes_override > 0),
  updated_at               TIMESTAMPTZ NOT NULL
);
