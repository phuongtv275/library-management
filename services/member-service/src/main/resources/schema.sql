CREATE TABLE IF NOT EXISTS members (
    id UUID PRIMARY KEY,
    member_code VARCHAR(64) NOT NULL UNIQUE,
    full_name VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL UNIQUE,
    card_status VARCHAR(32) NOT NULL,
    max_active_loans INT NOT NULL DEFAULT 5,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
