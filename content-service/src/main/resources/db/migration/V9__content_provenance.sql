CREATE TABLE content_sources (
    source_id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    kind TEXT NOT NULL,
    url TEXT NOT NULL,
    revision TEXT NOT NULL,
    retrieved_at TIMESTAMPTZ NOT NULL,
    license_spdx TEXT NOT NULL,
    license_text_sha256 TEXT NOT NULL,
    attribution TEXT NOT NULL,
    approval_ref TEXT NOT NULL,
    approved_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE content_provenance (
    resource_type TEXT NOT NULL,
    resource_id UUID NOT NULL,
    source_id TEXT NOT NULL REFERENCES content_sources(source_id),
    source_item_id VARCHAR(120) NOT NULL,
    content_hash TEXT NOT NULL,
    license_spdx TEXT,
    attribution TEXT,
    third_party BOOLEAN NOT NULL,
    transforms JSONB NOT NULL,
    agent_check_at TIMESTAMPTZ,
    reviewed_by UUID,
    reviewed_at TIMESTAMPTZ,
    CONSTRAINT content_provenance_resource_key UNIQUE (resource_type, resource_id)
);

CREATE INDEX content_provenance_source_idx ON content_provenance (source_id);
