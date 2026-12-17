package com.toeic.vocabulary.core;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "flashcards")
public class Flashcard {

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "content_version", nullable = false)
    private int contentVersion = 1;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "copied_from_card_id")
    private UUID copiedFromCardId;

    @Id
    @Column(name = "card_id", nullable = false)
    private UUID cardId;

    @Column(name = "deck_id", nullable = false)
    private UUID deckId;

    @Column(name = "position", nullable = false)
    private int position;

    @Column(name = "english_word", nullable = false, length = 120)
    private String englishWord;

    @Column(name = "ipa", nullable = false, length = 120)
    private String ipa;

    @Column(name = "part_of_speech", nullable = false, length = 32)
    private String partOfSpeech;

    @Column(name = "vietnamese_meaning", nullable = false, length = 300)
    private String vietnameseMeaning;

    @Column(name = "example_sentence_en", nullable = false, length = 500)
    private String exampleSentenceEn;

    @Column(name = "example_sentence_vi", nullable = false, length = 500)
    private String exampleSentenceVi;

    @Column(name = "toeic_tip", length = 400)
    private String toeicTip;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Flashcard() {}

    public Flashcard(UUID cardId, UUID deckId, int position, String englishWord, String ipa,
                     String partOfSpeech, String vietnameseMeaning, String exampleSentenceEn,
                     String exampleSentenceVi, String toeicTip, Instant createdAt) {
        this.cardId = cardId;
        this.deckId = deckId;
        this.position = position;
        this.englishWord = englishWord;
        this.ipa = ipa;
        this.partOfSpeech = partOfSpeech;
        this.vietnameseMeaning = vietnameseMeaning;
        this.exampleSentenceEn = exampleSentenceEn;
        this.exampleSentenceVi = exampleSentenceVi;
        this.toeicTip = toeicTip;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
        this.contentVersion = 1;
    }

    public static Flashcard create(UUID deckId, int position, String englishWord, String ipa,
                                   String partOfSpeech, String vietnameseMeaning, String exampleSentenceEn,
                                   String exampleSentenceVi, String toeicTip, Instant now) {
        return new Flashcard(UUID.randomUUID(), deckId, position, englishWord, ipa, partOfSpeech,
                vietnameseMeaning, exampleSentenceEn, exampleSentenceVi, toeicTip, now);
    }

    public static Flashcard copyFrom(UUID targetDeckId, int position, Flashcard source, Instant now) {
        Flashcard copy = new Flashcard(UUID.randomUUID(), targetDeckId, position, source.englishWord, source.ipa,
                source.partOfSpeech, source.vietnameseMeaning, source.exampleSentenceEn,
                source.exampleSentenceVi, source.toeicTip, now);
        copy.copiedFromCardId = source.cardId;
        return copy;
    }

    public void update(String englishWord, String ipa, String partOfSpeech, String vietnameseMeaning,
                       String exampleSentenceEn, String exampleSentenceVi, String toeicTip,
                       Integer position, Instant now) {
        if (englishWord != null) this.englishWord = englishWord;
        if (ipa != null) this.ipa = ipa;
        if (partOfSpeech != null) this.partOfSpeech = partOfSpeech;
        if (vietnameseMeaning != null) this.vietnameseMeaning = vietnameseMeaning;
        if (exampleSentenceEn != null) this.exampleSentenceEn = exampleSentenceEn;
        if (exampleSentenceVi != null) this.exampleSentenceVi = exampleSentenceVi;
        if (toeicTip != null) this.toeicTip = toeicTip;
        if (position != null) this.position = position;
        this.contentVersion += 1;
        this.updatedAt = now;
    }

    public void softDelete(Instant now) {
        this.deletedAt = now;
        this.updatedAt = now;
    }

    public void restore(int position, Instant now) {
        this.deletedAt = null;
        this.position = position;
        this.updatedAt = now;
    }

    public void moveToPosition(int position, Instant now) {
        this.position = position;
        this.updatedAt = now;
    }

    public UUID getCardId() { return cardId; }
    public UUID getDeckId() { return deckId; }
    public int getPosition() { return position; }
    public String getEnglishWord() { return englishWord; }
    public String getIpa() { return ipa; }
    public String getPartOfSpeech() { return partOfSpeech; }
    public String getVietnameseMeaning() { return vietnameseMeaning; }
    public String getExampleSentenceEn() { return exampleSentenceEn; }
    public String getExampleSentenceVi() { return exampleSentenceVi; }
    public String getToeicTip() { return toeicTip; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public int getContentVersion() { return contentVersion; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getCopiedFromCardId() { return copiedFromCardId; }
}
