CREATE TABLE exam_set (
    id uuid PRIMARY KEY,
    slug varchar(100) NOT NULL UNIQUE,
    owner_id uuid NOT NULL,
    published_revision_id uuid
);

CREATE TABLE exam_revision (
    id uuid PRIMARY KEY,
    set_id uuid NOT NULL REFERENCES exam_set(id),
    revision integer NOT NULL CHECK (revision > 0),
    state text NOT NULL CHECK (state IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    title text NOT NULL,
    tier text NOT NULL CHECK (tier IN ('FREE', 'PRO')),
    theme text NOT NULL,
    source text NOT NULL,
    license text NOT NULL,
    manifest_hash char(64) NOT NULL,
    UNIQUE (set_id, revision),
    UNIQUE (set_id, id)
);
ALTER TABLE exam_set ADD FOREIGN KEY (id, published_revision_id) REFERENCES exam_revision(set_id, id);

CREATE TABLE exam_section (
    id uuid PRIMARY KEY,
    revision_id uuid NOT NULL REFERENCES exam_revision(id),
    part integer NOT NULL CHECK (part BETWEEN 1 AND 7),
    UNIQUE (revision_id, part)
);

CREATE TABLE exam_group (
    id uuid PRIMARY KEY,
    section_id uuid NOT NULL REFERENCES exam_section(id),
    position integer NOT NULL CHECK (position > 0),
    group_key text NOT NULL,
    kind text NOT NULL,
    UNIQUE (section_id, position),
    UNIQUE (section_id, group_key)
);

CREATE TABLE exam_asset (
    id uuid PRIMARY KEY,
    revision_id uuid NOT NULL REFERENCES exam_revision(id),
    asset_ref text NOT NULL,
    source text NOT NULL,
    license text NOT NULL,
    sha256 char(64) NOT NULL,
    content_type text,
    payload bytea,
    state text NOT NULL DEFAULT 'PENDING',
    CHECK ((state = 'PENDING' AND payload IS NULL AND content_type IS NULL)
        OR (state = 'READY' AND payload IS NOT NULL AND content_type IS NOT NULL)),
    UNIQUE (revision_id, asset_ref)
);

CREATE TABLE exam_document (
    id uuid PRIMARY KEY,
    group_id uuid NOT NULL REFERENCES exam_group(id),
    position integer NOT NULL CHECK (position > 0),
    doc_key text NOT NULL,
    kind text NOT NULL,
    body text,
    transcript text,
    voices jsonb,
    image_prompt text,
    alt_text text,
    media_id uuid REFERENCES exam_asset(id),
    UNIQUE (group_id, position),
    UNIQUE (group_id, doc_key)
);

CREATE TABLE exam_question (
    id uuid PRIMARY KEY,
    group_id uuid NOT NULL REFERENCES exam_group(id),
    revision_id uuid NOT NULL REFERENCES exam_revision(id),
    exam_position integer NOT NULL CHECK (exam_position BETWEEN 1 AND 200),
    prompt text NOT NULL,
    choices jsonb NOT NULL,
    correct_choice char(1) NOT NULL CHECK (correct_choice IN ('A', 'B', 'C', 'D')),
    explanation text NOT NULL,
    UNIQUE (revision_id, exam_position)
);
