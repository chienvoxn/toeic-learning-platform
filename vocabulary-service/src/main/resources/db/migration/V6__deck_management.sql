ALTER TABLE decks
    ADD COLUMN owner_id UUID,
    ADD COLUMN visibility VARCHAR(10) NOT NULL DEFAULT 'PUBLIC',
    ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN content_version INT NOT NULL DEFAULT 1,
    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN license VARCHAR(64),
    ADD COLUMN author_attribution VARCHAR(300),
    ADD COLUMN source_note VARCHAR(500),
    ADD COLUMN rights_confirmed_at TIMESTAMPTZ,
    ADD COLUMN rights_confirmed_by UUID,
    ADD COLUMN deleted_at TIMESTAMPTZ,
    ADD COLUMN removed_at TIMESTAMPTZ,
    ADD COLUMN removed_by UUID,
    ADD COLUMN removed_reason_code VARCHAR(32),
    ADD COLUMN removed_note VARCHAR(500),
    ADD COLUMN removed_prev_visibility VARCHAR(10),
    ADD COLUMN copied_from_deck_id UUID,
    ADD COLUMN source_owner_id UUID,
    ADD COLUMN source_license VARCHAR(64),
    ADD COLUMN source_attribution VARCHAR(300),
    ADD COLUMN source_revision INT,
    ADD COLUMN copied_at TIMESTAMPTZ;

UPDATE decks SET visibility = CASE WHEN published THEN 'PUBLIC' ELSE 'PRIVATE' END,
    license = 'PROJECT_OWNED', source_note = 'seed V2';

ALTER TABLE decks
    DROP CONSTRAINT decks_category_check,
    ADD CONSTRAINT decks_category_check CHECK (category IN ('BUSINESS','OFFICE','TRAVEL','SHOPPING','FINANCE','OTHER')),
    ADD CONSTRAINT decks_visibility_check CHECK (visibility IN ('PRIVATE','PUBLIC')),
    ADD CONSTRAINT decks_status_check CHECK (status IN ('ACTIVE','ARCHIVED','DELETED','REMOVED')),
    ADD CONSTRAINT decks_publication_check CHECK (published = (status = 'ACTIVE' AND visibility = 'PUBLIC'));

ALTER TABLE flashcards
    ADD COLUMN deleted_at TIMESTAMPTZ,
    ADD COLUMN content_version INT NOT NULL DEFAULT 1,
    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN copied_from_card_id UUID,
    DROP CONSTRAINT uq_flashcards_deck_position;

CREATE UNIQUE INDEX uq_flashcards_live_deck_position ON flashcards (deck_id, position) WHERE deleted_at IS NULL;

CREATE TABLE deck_audit (
    audit_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    deck_id UUID NOT NULL REFERENCES decks(deck_id),
    actor_id UUID NOT NULL,
    actor_role VARCHAR(16) NOT NULL,
    action VARCHAR(24) NOT NULL,
    from_status VARCHAR(16) NOT NULL,
    from_visibility VARCHAR(10) NOT NULL,
    to_status VARCHAR(16) NOT NULL,
    to_visibility VARCHAR(10) NOT NULL,
    reason_code VARCHAR(32),
    note VARCHAR(500),
    at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_decks_owner_status ON decks (owner_id, status);
CREATE INDEX idx_decks_status_visibility ON decks (status, visibility);
CREATE INDEX idx_flashcards_deck_deleted ON flashcards (deck_id, deleted_at);
CREATE INDEX idx_deck_audit_deck_at ON deck_audit (deck_id, at DESC);
