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

    private UUID ownerId;
    @Enumerated(EnumType.STRING)
    private DeckVisibility visibility;
    @Enumerated(EnumType.STRING)
    private DeckStatus status;
    private long version;
    private Instant updatedAt;
    private String license;
    private String authorAttribution;
    private String sourceNote;
    private Instant rightsConfirmedAt;
    private UUID rightsConfirmedBy;
    private Instant deletedAt;
    private Instant removedAt;
    private UUID removedBy;
    private String removedReasonCode;
    private String removedNote;
    @Enumerated(EnumType.STRING)
    private DeckVisibility removedPrevVisibility;
    private UUID copiedFromDeckId;
    private int contentVersion = 1;
    private UUID sourceOwnerId;
    private String sourceLicense;
    private String sourceAttribution;
    private Integer sourceRevision;
    private Instant copiedAt;

    protected Deck() {}

    public Deck(UUID deckId, String slug, String title, String description, String category,
                String cefrLevel, boolean published, int displayOrder, Instant createdAt) {
        this.deckId = deckId;
        this.slug = slug;
        this.title = title;
        this.description = description;
        this.category = category;
        this.cefrLevel = cefrLevel;
        this.visibility = published ? DeckVisibility.PUBLIC : DeckVisibility.PRIVATE;
        this.status = DeckStatus.ACTIVE;
        this.published = published;
        this.updatedAt = createdAt;
        this.displayOrder = displayOrder;
        this.createdAt = createdAt;
    }

    public UUID getDeckId() { return deckId; }
    public String getSlug() { return slug; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public String getCategory() { return category; }
    public String getCefrLevel() { return cefrLevel; }
    public UUID getOwnerId() { return ownerId; }
    public DeckVisibility getVisibility() { return visibility; }
    public DeckStatus getStatus() { return status; }
    public long getVersion() { return version; }
    public String getLicense() { return license; }
    public String getAuthorAttribution() { return authorAttribution; }
    public String getRemovedReasonCode() { return removedReasonCode; }
    public UUID getCopiedFromDeckId() { return copiedFromDeckId; }
    public int getContentVersion() { return contentVersion; }
    public UUID getSourceOwnerId() { return sourceOwnerId; }
    public String getSourceLicense() { return sourceLicense; }
    public String getSourceAttribution() { return sourceAttribution; }
    public Integer getSourceRevision() { return sourceRevision; }
    public Instant getCopiedAt() { return copiedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public Instant getRemovedAt() { return removedAt; }
    public UUID getRemovedBy() { return removedBy; }
    public String getRemovedNote() { return removedNote; }
    public DeckVisibility getRemovedPrevVisibility() { return removedPrevVisibility; }

    static Deck create(UUID owner, VocabularyViews.DeckMetadata data, Instant now) {
        UUID id = UUID.randomUUID();
        Deck deck = new Deck(id, "u-" + id, data.title(), data.description(), data.category(),
                data.cefrLevel(), false, Integer.MAX_VALUE - 1, now);
        deck.ownerId = owner;
        return deck;
    }

    static Deck copyFrom(UUID newOwner, Deck source, String titleOverride, Instant now) {
        UUID id = UUID.randomUUID();
        String slug = "u-" + id.toString().replace("-", "").substring(0, 10);
        String title = (titleOverride != null && !titleOverride.isBlank()) ? titleOverride.trim() : source.title;
        Deck deck = new Deck(id, slug, title, source.description, source.category,
                source.cefrLevel, false, Integer.MAX_VALUE - 1, now);
        deck.ownerId = newOwner;
        deck.copiedFromDeckId = source.deckId;
        boolean isCopy = source.copiedFromDeckId != null;
        deck.sourceOwnerId = isCopy ? source.sourceOwnerId : source.ownerId;
        deck.sourceLicense = isCopy ? source.sourceLicense : source.license;
        deck.sourceAttribution = isCopy ? source.sourceAttribution : source.authorAttribution;
        deck.sourceRevision = isCopy ? source.sourceRevision : source.contentVersion;
        deck.copiedAt = now;
        return deck;
    }

    void updateMetadata(VocabularyViews.DeckMetadata data, Instant now) {
        if (data.title() != null) title = data.title();
        if (data.description() != null) description = data.description();
        if (data.category() != null) category = data.category();
        if (data.cefrLevel() != null) cefrLevel = data.cefrLevel();
        if (data.license() != null) license = data.license();
        if (data.authorAttribution() != null) authorAttribution = data.authorAttribution();
        if (data.sourceNote() != null) sourceNote = data.sourceNote();
        touch(now);
    }

    void transition(DeckStatus nextStatus, DeckVisibility nextVisibility,
                    VocabularyViews.PublishDeckRequest publication, UUID actor, Instant now) {
        status = nextStatus;
        visibility = nextVisibility;
        published = status == DeckStatus.ACTIVE && visibility == DeckVisibility.PUBLIC;
        deletedAt = status == DeckStatus.DELETED ? now : null;
        if (publication != null) {
            license = publication.license();
            authorAttribution = publication.authorAttribution();
            sourceNote = publication.sourceNote();
            rightsConfirmedAt = now;
            rightsConfirmedBy = actor;
        }
        touch(now);
    }

    void adminRemove(UUID adminId, String reasonCode, String note, Instant now) {
        this.removedPrevVisibility = this.visibility;
        this.removedAt = now;
        this.removedBy = adminId;
        this.removedReasonCode = reasonCode;
        this.removedNote = note;
        this.status = DeckStatus.REMOVED;
        this.published = false;
        touch(now);
    }

    void adminRestore(DeckVisibility restoreAs, Instant now) {
        this.status = DeckStatus.ACTIVE;
        this.visibility = restoreAs;
        this.published = restoreAs == DeckVisibility.PUBLIC;
        this.deletedAt = null;
        this.removedAt = null;
        this.removedBy = null;
        this.removedReasonCode = null;
        this.removedNote = null;
        this.removedPrevVisibility = null;
        touch(now);
    }

    public void touchContent(Instant now) {
        contentVersion++;
        updatedAt = now;
    }

    private void touch(Instant now) {
        version++;
        updatedAt = now;
    }
    public int getDisplayOrder() { return displayOrder; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
