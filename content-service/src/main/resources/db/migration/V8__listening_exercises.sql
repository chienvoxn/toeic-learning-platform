CREATE TABLE listening_exercise_questions (
    question_id    UUID PRIMARY KEY,
    lesson_id      UUID NOT NULL REFERENCES listening_lessons(lesson_id) ON DELETE CASCADE,
    position       INTEGER NOT NULL CHECK (position BETWEEN 1 AND 30),
    prompt         VARCHAR(500) NOT NULL CHECK (btrim(prompt) <> ''),
    option_a       VARCHAR(200) NOT NULL CHECK (btrim(option_a) <> ''),
    option_b       VARCHAR(200) NOT NULL CHECK (btrim(option_b) <> ''),
    option_c       VARCHAR(200) NOT NULL CHECK (btrim(option_c) <> ''),
    option_d       VARCHAR(200) CHECK (option_d IS NULL OR btrim(option_d) <> ''),
    correct_choice CHAR(1) NOT NULL CHECK (correct_choice IN ('A','B','C','D')),
    explanation    VARCHAR(1000),
    start_ms       INTEGER,
    end_ms         INTEGER,
    CONSTRAINT uq_exercise_position UNIQUE (lesson_id, position),
    CONSTRAINT ck_exercise_correct_exists CHECK (correct_choice <> 'D' OR option_d IS NOT NULL),
    CONSTRAINT ck_exercise_window CHECK (
        (start_ms IS NULL AND end_ms IS NULL)
        OR (start_ms IS NOT NULL AND end_ms IS NOT NULL AND start_ms >= 0 AND end_ms > start_ms AND end_ms <= 43200000)
    )
);
