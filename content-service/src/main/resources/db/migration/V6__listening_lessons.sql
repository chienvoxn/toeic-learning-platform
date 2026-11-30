CREATE TABLE listening_lessons (
    lesson_id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL,
    scope VARCHAR(8) NOT NULL CHECK (scope IN ('PRIVATE', 'CATALOG')),
    status VARCHAR(12) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED', 'TAKEN_DOWN', 'DELETED')),
    status_before_takedown VARCHAR(12),
    source_type VARCHAR(8) NOT NULL CHECK (source_type IN ('UPLOAD', 'YOUTUBE')),
    media_id UUID REFERENCES listening_media(media_id),
    youtube_video_id CHAR(11),
    youtube_embed_checked_at TIMESTAMPTZ,
    youtube_embeddable BOOLEAN,
    youtube_embed_reason VARCHAR(24),
    title VARCHAR(160) NOT NULL,
    description VARCHAR(2000),
    topic VARCHAR(24),
    level VARCHAR(16),
    linked_quiz_id UUID,
    rights_confirmed_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT ck_listening_one_source CHECK (
        (source_type = 'UPLOAD' AND media_id IS NOT NULL AND youtube_video_id IS NULL) OR
        (source_type = 'YOUTUBE' AND youtube_video_id IS NOT NULL AND media_id IS NULL)
    ),
    CONSTRAINT ck_listening_private_no_draft CHECK (scope = 'CATALOG' OR status <> 'DRAFT'),
    CONSTRAINT ck_listening_youtube_id CHECK (youtube_video_id IS NULL OR youtube_video_id ~ '^[A-Za-z0-9_-]{11}$')
);

CREATE UNIQUE INDEX uq_listening_lesson_media ON listening_lessons(media_id)
    WHERE media_id IS NOT NULL AND status <> 'DELETED';
CREATE INDEX ix_listening_lessons_owner ON listening_lessons(owner_user_id, status, updated_at DESC);
CREATE INDEX ix_listening_lessons_catalog ON listening_lessons(scope, status, topic, level, published_at DESC);

CREATE TABLE listening_transcript_segments (
    lesson_id UUID NOT NULL REFERENCES listening_lessons(lesson_id) ON DELETE CASCADE,
    seq INTEGER NOT NULL CHECK (seq >= 0),
    start_ms INTEGER NOT NULL CHECK (start_ms >= 0),
    end_ms INTEGER NOT NULL,
    text VARCHAR(500) NOT NULL,
    PRIMARY KEY (lesson_id, seq),
    CONSTRAINT ck_segment_order CHECK (end_ms > start_ms)
);
