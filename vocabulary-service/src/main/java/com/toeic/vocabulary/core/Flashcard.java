package com.toeic.vocabulary.core;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "flashcards")
public class Flashcard {

    private Instant deletedAt;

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
}
