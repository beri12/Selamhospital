-- The shared platform library maps the outbox table in every service, and the
-- audit consumer needs a processed event table to stay idempotent when Kafka
-- redelivers.
CREATE TABLE outbox_event (
    id              UUID PRIMARY KEY,
    aggregate_type  VARCHAR(80)  NOT NULL,
    aggregate_id    UUID         NOT NULL,
    event_type      VARCHAR(120) NOT NULL,
    event_version   INTEGER      NOT NULL DEFAULT 1,
    organization_id UUID         NOT NULL,
    facility_id     UUID,
    payload         JSONB        NOT NULL,
    correlation_id  VARCHAR(64),
    occurred_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    published_at    TIMESTAMPTZ,
    attempts        INTEGER      NOT NULL DEFAULT 0
);
CREATE INDEX idx_outbox_unpublished ON outbox_event (occurred_at) WHERE published_at IS NULL;

CREATE TABLE processed_event (
    event_id     UUID PRIMARY KEY,
    event_type   VARCHAR(120) NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);
