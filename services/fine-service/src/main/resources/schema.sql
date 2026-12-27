CREATE TABLE IF NOT EXISTS fines (
    id UUID PRIMARY KEY,
    loan_id UUID NOT NULL UNIQUE,
    member_id UUID NOT NULL,
    overdue_days INT NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    paid_at TIMESTAMPTZ NULL
);

CREATE INDEX IF NOT EXISTS idx_fines_member_id ON fines (member_id);

CREATE TABLE IF NOT EXISTS processed_events (
    event_id UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
