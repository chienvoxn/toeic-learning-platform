CREATE TABLE listening_exercise_attempts (
  attempt_id      UUID PRIMARY KEY,
  user_id         UUID NOT NULL,
  lesson_id       UUID NOT NULL,
  lesson_version  BIGINT NOT NULL,
  lesson_title    VARCHAR(160) NOT NULL,
  lesson_topic    VARCHAR(24),
  lesson_level    VARCHAR(16),
  status          VARCHAR(12) NOT NULL CHECK (status IN ('IN_PROGRESS','SUBMITTED','EXPIRED')),
  total_questions INTEGER NOT NULL CHECK (total_questions BETWEEN 1 AND 30),
  correct_count   INTEGER,
  started_at      TIMESTAMPTZ NOT NULL,
  expires_at      TIMESTAMPTZ NOT NULL,
  submitted_at    TIMESTAMPTZ,
  CONSTRAINT ck_attempt_expiry CHECK (expires_at > started_at),
  CONSTRAINT ck_attempt_submitted CHECK (
    (status = 'SUBMITTED' AND submitted_at IS NOT NULL AND correct_count IS NOT NULL AND submitted_at >= started_at AND submitted_at < expires_at)
    OR (status <> 'SUBMITTED' AND submitted_at IS NULL AND correct_count IS NULL)),
  CONSTRAINT ck_attempt_count CHECK (correct_count IS NULL OR (correct_count >= 0 AND correct_count <= total_questions))
);
CREATE UNIQUE INDEX uq_exercise_active ON listening_exercise_attempts(user_id, lesson_id) WHERE status = 'IN_PROGRESS';
CREATE INDEX ix_exercise_attempts_user ON listening_exercise_attempts(user_id, submitted_at DESC, attempt_id DESC) WHERE status = 'SUBMITTED';
CREATE INDEX ix_exercise_attempts_window ON listening_exercise_attempts(user_id, started_at DESC);
CREATE INDEX ix_exercise_attempts_cleanup ON listening_exercise_attempts(status, expires_at);

CREATE TABLE listening_exercise_answers (
  attempt_id     UUID NOT NULL REFERENCES listening_exercise_attempts(attempt_id) ON DELETE CASCADE,
  position       INTEGER NOT NULL CHECK (position BETWEEN 1 AND 30),
  question_id    UUID NOT NULL,
  prompt         VARCHAR(500) NOT NULL,
  option_a       VARCHAR(200) NOT NULL,
  option_b       VARCHAR(200) NOT NULL,
  option_c       VARCHAR(200) NOT NULL,
  option_d       VARCHAR(200),
  correct_choice CHAR(1) NOT NULL CHECK (correct_choice IN ('A','B','C','D')),
  explanation    VARCHAR(1000),
  start_ms       INTEGER,
  end_ms         INTEGER,
  chosen_choice  CHAR(1) CHECK (chosen_choice IS NULL OR chosen_choice IN ('A','B','C','D')),
  is_correct     BOOLEAN,
  PRIMARY KEY (attempt_id, position),
  CONSTRAINT ck_answer_correct_exists CHECK (correct_choice <> 'D' OR option_d IS NOT NULL),
  CONSTRAINT ck_answer_chosen_exists CHECK (chosen_choice IS NULL OR chosen_choice <> 'D' OR option_d IS NOT NULL),
  CONSTRAINT ck_answer_window CHECK (
    (start_ms IS NULL AND end_ms IS NULL)
    OR (start_ms IS NOT NULL AND end_ms IS NOT NULL AND start_ms >= 0 AND end_ms > start_ms AND end_ms <= 43200000)),
  CONSTRAINT ck_answer_graded CHECK (is_correct IS NULL OR is_correct = (chosen_choice IS NOT NULL AND chosen_choice = correct_choice))
);
