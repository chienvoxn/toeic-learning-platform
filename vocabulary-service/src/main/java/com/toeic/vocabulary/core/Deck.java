package com.toeic.vocabulary.core;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "decks")
public class Deck {

    @Id
    @Column(name = "deck_id", nullable = false)
    private UUID deckId;

    @Column(name = "slug", nullable = false, unique = true, length = 80)
    private String slug;

    @Column(name = "title", nullable = false, length = 160)
    private String title;

    @Column(name = "description", nullable = false, length = 500)
    private String description;

    @Column(name = "category", nullable = false, length = 40)
    private String category;

    @Column(name = "cefr_level", nullable = false, length = 10)
    private String cefrLevel;

    @Column(name = "published", nullable = false)
    private boolean published;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Deck() {}

    public Deck(UUID deckId, String slug, String title, String description, String category,
                String cefrLevel, boolean published, int displayOrder, Instant createdAt) {
        this.deckId = deckId;
        this.slug = slug;
        this.title = title;
        this.description = description;
        this.category = category;
        this.cefrLevel = cefrLevel;
        this.published = published;
        this.displayOrder = displayOrder;
        this.createdAt = createdAt;
    }

    public UUID getDeckId() { return deckId; }
    public String getSlug() { return slug; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public String getCategory() { return category; }
    public String getCefrLevel() { return cefrLevel; }
    public boolean isPublished() { return published; }
    public int getDisplayOrder() { return displayOrder; }
    public Instant getCreatedAt() { return createdAt; }
}
