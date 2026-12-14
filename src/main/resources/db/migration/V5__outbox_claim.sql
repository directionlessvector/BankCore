-- Two-phase outbox claim: short TX sets claimed_at, Kafka publish runs without row locks,
-- then a second TX marks published_at (or clears claim + increments attempts on failure).
-- Stale claimed_at rows may be reclaimed by another relay instance.

ALTER TABLE outbox_events
    ADD COLUMN claimed_at TIMESTAMPTZ;

CREATE INDEX idx_outbox_claimable
    ON outbox_events (created_at)
    WHERE published_at IS NULL;
