-- Policy search (RAG): documents, their chunks, a 768-number embedding per chunk, and a keyword index.
-- No vector index on purpose: ~200 chunks are scanned exactly, which is fast and never misses a match.
-- Add an HNSW index when the corpus reaches tens of thousands of chunks.

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE policy_document (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    slug         TEXT NOT NULL UNIQUE,          -- file name, stable across re-ingest
    title        TEXT NOT NULL,
    doc_type     TEXT NOT NULL CHECK (doc_type IN ('policy', 'contract')),
    content_hash TEXT NOT NULL,
    embed_model  TEXT NOT NULL,
    ingested_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE policy_chunk (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id BIGINT NOT NULL REFERENCES policy_document (id) ON DELETE CASCADE,
    doc_title   TEXT NOT NULL,                 -- copied from policy_document so the keyword index can use it
    section     TEXT NOT NULL,
    chunk_index INT  NOT NULL,
    content     TEXT NOT NULL,
    embedding   vector(768) NOT NULL,
    -- Title and section weigh more than body text: "Techwave warranty" should rank Techwave's
    -- warranty above every other contract's warranty section.
    content_tsv tsvector GENERATED ALWAYS AS
                (setweight(to_tsvector('english', doc_title || ' ' || section), 'A')
                 || to_tsvector('english', content)) STORED,
    UNIQUE (document_id, chunk_index)
);

CREATE INDEX policy_chunk_tsv_idx ON policy_chunk USING gin (content_tsv);
