CREATE TABLE IF NOT EXISTS notifications (
    id UUID PRIMARY KEY,
    member_id UUID NOT NULL,
    type VARCHAR(64) NOT NULL,
    reference_id UUID NOT NULL,
    message TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    correlation_id VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_notifications_member_id ON notifications (member_id);

CREATE TABLE IF NOT EXISTS processed_events (
    event_id UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
