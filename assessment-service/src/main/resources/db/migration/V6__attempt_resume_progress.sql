ALTER TABLE attempts
    ADD COLUMN current_position INTEGER,
    ADD COLUMN elapsed_seconds INTEGER,
    ADD COLUMN progress_revision BIGINT,
    ADD COLUMN progress_updated_at TIMESTAMP WITH TIME ZONE;
