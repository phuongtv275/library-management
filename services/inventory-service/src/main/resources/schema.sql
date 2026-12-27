CREATE TABLE IF NOT EXISTS book_copies (
    id UUID PRIMARY KEY,
    book_id UUID NOT NULL,
    copy_code VARCHAR(64) NOT NULL UNIQUE,
    status VARCHAR(32) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_book_copies_book_status ON book_copies (book_id, status);
