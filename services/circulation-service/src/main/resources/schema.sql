CREATE TABLE IF NOT EXISTS loans (
    id UUID PRIMARY KEY,
    member_id UUID NOT NULL,
    book_id UUID NOT NULL,
    copy_id UUID NOT NULL,
    borrowed_at TIMESTAMPTZ NOT NULL,
    due_date TIMESTAMPTZ NOT NULL,
    returned_at TIMESTAMPTZ NULL,
    renew_count INT NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_active_loan_copy ON loans (copy_id) WHERE status = 'ACTIVE';
CREATE INDEX IF NOT EXISTS idx_loans_member_status ON loans (member_id, status);

CREATE TABLE IF NOT EXISTS idempotency_keys (
    idempotency_key VARCHAR(255) PRIMARY KEY,
    request_hash VARCHAR(64) NOT NULL,
    response_status INT NOT NULL,
    response_body TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
