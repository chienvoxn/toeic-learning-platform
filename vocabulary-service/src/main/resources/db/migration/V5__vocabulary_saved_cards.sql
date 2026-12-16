CREATE TABLE learner_saved_decks (
    learner_id UUID PRIMARY KEY,
    deck_id UUID NOT NULL UNIQUE
);

CREATE TABLE learner_saved_cards (
    learner_id UUID NOT NULL REFERENCES learner_saved_decks (learner_id),
    card_id UUID NOT NULL REFERENCES flashcards (card_id),
    saved_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (learner_id, card_id)
);

CREATE INDEX idx_learner_saved_cards_card_id ON learner_saved_cards (card_id);
