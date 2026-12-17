package com.toeic.vocabulary.data.persistence;

final class PublicLibraryQueries {
    static final String PUBLIC_LIBRARY_SPEC = "(d.status = 'ACTIVE' AND d.visibility = 'PUBLIC')";
    static final String LIVE_CARD = "f.deleted_at IS NULL";
    static final String PUBLIC_CARD = PUBLIC_LIBRARY_SPEC + " AND " + LIVE_CARD;
    static final String HAS_PROGRESS = """
            EXISTS (SELECT 1 FROM learner_card_progress prior
                JOIN flashcards studied ON studied.card_id = prior.card_id
                WHERE prior.learner_id = :learnerId AND studied.deck_id = d.deck_id)
            """;
    static final String STUDY_DECK = "(" + PUBLIC_LIBRARY_SPEC
            + " OR (d.status IN ('ACTIVE','ARCHIVED') AND d.owner_id = :learnerId)"
            + " OR (d.status = 'ARCHIVED' AND d.visibility = 'PUBLIC' AND " + HAS_PROGRESS + "))";
    static final String STUDY_CARD = STUDY_DECK + " AND " + LIVE_CARD;

    private PublicLibraryQueries() {}
}
