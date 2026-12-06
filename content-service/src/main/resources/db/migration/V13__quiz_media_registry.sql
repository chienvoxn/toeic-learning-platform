-- CM-3 (EVO 1.6): Additive quiz media registry and many-to-many question media links.
-- Never modifies existing tables or deletes legacy media data.

CREATE TABLE quiz_media (
    media_id UUID PRIMARY KEY,
    file_name TEXT NOT NULL UNIQUE,
    uploader_user_id UUID NULL,
    kind TEXT NULL CHECK (kind IS NULL OR kind IN ('AUDIO', 'IMAGE')),
    declared_mime TEXT NULL,
    verified_mime TEXT NULL,
    sha256 CHAR(64) NULL CHECK (sha256 IS NULL OR sha256 ~ '^[0-9a-f]{64}$'),
    size_bytes BIGINT NULL CHECK (size_bytes IS NULL OR size_bytes >= 0),
    status TEXT NOT NULL CHECK (status IN ('UNLINKED', 'READY', 'QUARANTINED', 'REJECTED')),
    legacy BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    verified_at TIMESTAMPTZ NULL,
    CONSTRAINT quiz_media_file_name_safe_chk CHECK (
        length(btrim(file_name)) > 0
        AND length(file_name) <= 512
        AND file_name = btrim(file_name)
        AND position('/' in file_name) = 0
        AND position(chr(92) in file_name) = 0
        AND position('..' in file_name) = 0
        AND file_name <> '.'
    ),
    CONSTRAINT quiz_media_ready_fields_chk CHECK (
        status <> 'READY'
        OR (
            kind IS NOT NULL
            AND verified_mime IS NOT NULL
            AND sha256 IS NOT NULL
            AND size_bytes IS NOT NULL
            AND size_bytes > 0
            AND verified_at IS NOT NULL
        )
    ),
    CONSTRAINT quiz_media_unlinked_kind_chk CHECK (
        status <> 'UNLINKED' OR kind IS NOT NULL
    )
);

CREATE INDEX ix_quiz_media_status ON quiz_media (status);
CREATE INDEX ix_quiz_media_uploader ON quiz_media (uploader_user_id) WHERE uploader_user_id IS NOT NULL;

CREATE TABLE quiz_media_links (
    link_id UUID PRIMARY KEY,
    media_id UUID NOT NULL REFERENCES quiz_media(media_id),
    quiz_id UUID NOT NULL,
    question_id UUID NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('AUDIO', 'IMAGE')),
    removed_at TIMESTAMPTZ NULL
);

CREATE INDEX ix_quiz_media_links_media ON quiz_media_links (media_id);
CREATE INDEX ix_quiz_media_links_media_active ON quiz_media_links (media_id) WHERE removed_at IS NULL;
CREATE INDEX ix_quiz_media_links_quiz_question_active
    ON quiz_media_links (quiz_id, question_id, role)
    WHERE removed_at IS NULL;
CREATE UNIQUE INDEX uq_quiz_media_links_active_slot
    ON quiz_media_links (quiz_id, question_id, role)
    WHERE removed_at IS NULL;
