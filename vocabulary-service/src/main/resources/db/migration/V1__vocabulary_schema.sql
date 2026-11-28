CREATE TABLE decks (
    deck_id       UUID PRIMARY KEY,
    slug          VARCHAR(80)  NOT NULL UNIQUE,
    title         VARCHAR(160) NOT NULL,
    description   VARCHAR(500) NOT NULL,
    category      VARCHAR(40)  NOT NULL CHECK (category IN ('BUSINESS','OFFICE','TRAVEL','SHOPPING','FINANCE')),
    cefr_level    VARCHAR(10)  NOT NULL,
    published     BOOLEAN      NOT NULL DEFAULT TRUE,
    display_order INTEGER      NOT NULL CHECK (display_order >= 1),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE flashcards (
    card_id             UUID PRIMARY KEY,
    deck_id             UUID         NOT NULL REFERENCES decks(deck_id),
    position            INTEGER      NOT NULL CHECK (position >= 1),
    english_word        VARCHAR(120) NOT NULL,
    ipa                 VARCHAR(120) NOT NULL,
    part_of_speech      VARCHAR(32)  NOT NULL,
    vietnamese_meaning  VARCHAR(300) NOT NULL,
    example_sentence_en VARCHAR(500) NOT NULL,
    example_sentence_vi VARCHAR(500) NOT NULL,
    toeic_tip           VARCHAR(400),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_flashcards_deck_position UNIQUE (deck_id, position)
);

CREATE TABLE learner_card_progress (
    progress_id      UUID PRIMARY KEY,
    learner_id       UUID          NOT NULL,
    card_id          UUID          NOT NULL REFERENCES flashcards(card_id),
    state            VARCHAR(20)   NOT NULL CHECK (state IN ('NEW','LEARNING','REVIEW','RELEARNING')),
    ease_factor      NUMERIC(4,2)  NOT NULL DEFAULT 2.50 CHECK (ease_factor >= 1.30 AND ease_factor <= 3.00),
    interval_days    INTEGER       NOT NULL DEFAULT 0 CHECK (interval_days >= 0 AND interval_days <= 365),
    repetitions      INTEGER       NOT NULL DEFAULT 0 CHECK (repetitions >= 0),
    learning_step    INTEGER       NOT NULL DEFAULT 0 CHECK (learning_step >= 0),
    due_at           TIMESTAMPTZ   NOT NULL,
    last_reviewed_at TIMESTAMPTZ   NOT NULL,
    review_count     INTEGER       NOT NULL DEFAULT 0 CHECK (review_count >= 0),
    lapse_count      INTEGER       NOT NULL DEFAULT 0 CHECK (lapse_count >= 0),
    last_rating      VARCHAR(10)   CHECK (last_rating IN ('AGAIN','HARD','GOOD','EASY')),
    version          BIGINT        NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT uq_learner_card UNIQUE (learner_id, card_id)
);

CREATE TABLE review_logs (
    review_id                 UUID PRIMARY KEY,
    request_id                UUID         NOT NULL,
    learner_id                UUID         NOT NULL,
    card_id                   UUID         NOT NULL REFERENCES flashcards(card_id),
    deck_id                   UUID         NOT NULL REFERENCES decks(deck_id),
    rating                    VARCHAR(10)  NOT NULL CHECK (rating IN ('AGAIN','HARD','GOOD','EASY')),
    quality                   SMALLINT     NOT NULL CHECK (quality IN (1, 3, 4, 5)),
    prev_state                VARCHAR(20)  NOT NULL CHECK (prev_state IN ('NEW','LEARNING','REVIEW','RELEARNING')),
    new_state                 VARCHAR(20)  NOT NULL CHECK (new_state IN ('NEW','LEARNING','REVIEW','RELEARNING')),
    prev_interval_days        INTEGER      NOT NULL CHECK (prev_interval_days >= 0),
    new_interval_days         INTEGER      NOT NULL CHECK (new_interval_days >= 0),
    interval_duration_seconds BIGINT       NOT NULL CHECK (interval_duration_seconds >= 0),
    prev_ease_factor          NUMERIC(4,2) NOT NULL,
    new_ease_factor           NUMERIC(4,2) NOT NULL,
    repetitions               INTEGER      NOT NULL DEFAULT 0 CHECK (repetitions >= 0),
    learning_step             INTEGER      NOT NULL DEFAULT 0 CHECK (learning_step >= 0),
    lapse_count               INTEGER      NOT NULL DEFAULT 0 CHECK (lapse_count >= 0),
    due_at                    TIMESTAMPTZ  NOT NULL,
    reviewed_at               TIMESTAMPTZ  NOT NULL,
    version                   BIGINT       NOT NULL CHECK (version >= 1),
    algorithm_version         VARCHAR(32)  NOT NULL DEFAULT 'SM2-TOEIC-v1',
    CONSTRAINT uq_review_logs_learner_request UNIQUE (learner_id, request_id)
);

CREATE INDEX idx_flashcards_deck_pos      ON flashcards (deck_id, position ASC);
CREATE INDEX idx_progress_learner_due     ON learner_card_progress (learner_id, due_at ASC);
CREATE INDEX idx_progress_learner_state   ON learner_card_progress (learner_id, state);
CREATE INDEX idx_review_logs_learner_time ON review_logs (learner_id, reviewed_at DESC);
