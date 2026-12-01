CREATE TABLE listening_moderation_log (
  log_id         UUID PRIMARY KEY,
  actor_user_id  UUID NOT NULL,
  lesson_id      UUID,
  target_user_id UUID,
  action         VARCHAR(24) NOT NULL,
  reason_code    VARCHAR(16),
  note           VARCHAR(500),
  created_at     TIMESTAMPTZ NOT NULL
);

CREATE INDEX ix_listening_moderation_lesson ON listening_moderation_log(lesson_id, created_at DESC);
