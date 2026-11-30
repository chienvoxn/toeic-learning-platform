CREATE TABLE listening_progress (
  user_id          UUID NOT NULL,
  lesson_id        UUID NOT NULL,
  last_position_ms INTEGER NOT NULL DEFAULT 0 CHECK (last_position_ms BETWEEN 0 AND 43200000),
  max_position_ms  INTEGER NOT NULL DEFAULT 0 CHECK (max_position_ms  BETWEEN 0 AND 43200000),
  completed        BOOLEAN NOT NULL DEFAULT FALSE,
  playback_rate    NUMERIC(3,2) NOT NULL DEFAULT 1.00 CHECK (playback_rate BETWEEN 0.25 AND 4.00),
  updated_at       TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (user_id, lesson_id)
);
CREATE INDEX ix_listening_progress_user ON listening_progress(user_id, updated_at DESC);

CREATE TABLE listening_notes (
  note_id     UUID PRIMARY KEY,
  user_id     UUID NOT NULL,
  lesson_id   UUID NOT NULL,
  position_ms INTEGER CHECK (position_ms >= 0),
  body        VARCHAR(2000) NOT NULL CHECK (length(btrim(body)) > 0),
  version     BIGINT NOT NULL DEFAULT 0,
  created_at  TIMESTAMPTZ NOT NULL,
  updated_at  TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_listening_notes_user_lesson ON listening_notes(user_id, lesson_id, created_at);
-- user_id/lesson_id are opaque UUID references; NO cross-database foreign keys.
