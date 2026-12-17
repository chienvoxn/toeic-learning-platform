ALTER TABLE attempts
    ALTER COLUMN quiz_id DROP NOT NULL,
    ADD COLUMN test_id uuid,
    ADD COLUMN test_title text,
    ADD COLUMN revision_id uuid,
    ADD COLUMN revision integer,
    ADD COLUMN duration_minutes integer,
    ADD COLUMN idempotency_key uuid,
    ADD COLUMN finish_reason varchar(16),
    ADD COLUMN structure jsonb,
    ADD CONSTRAINT attempt_source CHECK ((quiz_id IS NULL) <> (test_id IS NULL)),
    ADD CONSTRAINT attempt_structured_metadata CHECK (test_id IS NULL OR (
        test_title IS NOT NULL AND revision_id IS NOT NULL AND revision IS NOT NULL
        AND duration_minutes IS NOT NULL AND duration_minutes BETWEEN 5 AND 120
        AND duration_minutes % 5 = 0 AND idempotency_key IS NOT NULL AND structure IS NOT NULL
    )),
    ADD CONSTRAINT attempt_idempotency UNIQUE (user_id, idempotency_key);

ALTER TABLE attempt_questions
    ALTER COLUMN option_a TYPE text,
    ALTER COLUMN option_b TYPE text,
    ALTER COLUMN option_c TYPE text,
    ALTER COLUMN option_d TYPE text,
    ADD COLUMN part integer CHECK (part BETWEEN 1 AND 7),
    ADD COLUMN exam_position integer CHECK (exam_position BETWEEN 1 AND 200);
