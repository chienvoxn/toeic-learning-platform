CREATE TABLE game_processed_events (
    event_id UUID PRIMARY KEY
);

CREATE TABLE xp_ledger (
    ledger_id UUID PRIMARY KEY,
    learner_id UUID NOT NULL,
    event_id UUID NOT NULL UNIQUE,
    activity_key TEXT NOT NULL UNIQUE,
    source VARCHAR(24) NOT NULL CHECK (source IN ('FLASHCARD', 'LISTENING_EXERCISE', 'DAILY_GOAL')),
    xp_awarded INTEGER NOT NULL CHECK (xp_awarded >= 0),
    day_local DATE NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    awarded_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_xp_ledger_learner_history ON xp_ledger (learner_id, awarded_at DESC, ledger_id DESC);
CREATE INDEX idx_xp_ledger_learner_source ON xp_ledger (learner_id, source);

CREATE TABLE daily_xp (
    learner_id UUID NOT NULL,
    day_local DATE NOT NULL,
    source VARCHAR(24) NOT NULL CHECK (source IN ('FLASHCARD', 'LISTENING_EXERCISE')),
    xp INTEGER NOT NULL CHECK (xp >= 0),
    PRIMARY KEY (learner_id, day_local, source)
);

CREATE TABLE learner_active_day (
    learner_id UUID NOT NULL,
    day_local DATE NOT NULL,
    PRIMARY KEY (learner_id, day_local)
);

CREATE TABLE learner_game_state (
    learner_id UUID PRIMARY KEY,
    total_xp BIGINT NOT NULL DEFAULT 0 CHECK (total_xp >= 0),
    level INTEGER NOT NULL DEFAULT 1 CHECK (level >= 1),
    current_streak INTEGER NOT NULL DEFAULT 0 CHECK (current_streak >= 0),
    longest_streak INTEGER NOT NULL DEFAULT 0 CHECK (longest_streak >= current_streak),
    last_active_day DATE,
    daily_goal_xp INTEGER NOT NULL,
    version BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE learner_badge (
    learner_id UUID NOT NULL,
    badge_code VARCHAR(32) NOT NULL,
    awarded_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (learner_id, badge_code)
);

CREATE TABLE daily_goal_award (
    learner_id UUID NOT NULL,
    day_local DATE NOT NULL,
    awarded_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (learner_id, day_local)
);
