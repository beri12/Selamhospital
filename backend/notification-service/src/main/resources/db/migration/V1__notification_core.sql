CREATE TABLE notification_templates (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    code            VARCHAR(80)  NOT NULL,
    channel         VARCHAR(20)  NOT NULL,
    language        VARCHAR(10)  NOT NULL DEFAULT 'am',
    subject         VARCHAR(200),
    body            TEXT         NOT NULL,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT uq_template UNIQUE (organization_id, code, channel, language),
    CONSTRAINT chk_channel CHECK (channel IN ('SMS', 'EMAIL', 'PUSH', 'IN_APP'))
);

CREATE TABLE notification_preferences (
    id          UUID PRIMARY KEY,
    subject_id  UUID        NOT NULL,
    subject_type VARCHAR(20) NOT NULL DEFAULT 'PATIENT',
    channel     VARCHAR(20) NOT NULL,
    opted_in    BOOLEAN     NOT NULL DEFAULT TRUE,
    quiet_from  TIME,
    quiet_to    TIME,
    CONSTRAINT uq_preference UNIQUE (subject_id, channel)
);

CREATE TABLE notification_requests (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    template_code   VARCHAR(80)  NOT NULL,
    channel         VARCHAR(20)  NOT NULL,
    recipient       VARCHAR(255) NOT NULL,
    payload         JSONB        NOT NULL,
    scheduled_for   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    status          VARCHAR(30)  NOT NULL DEFAULT 'QUEUED',
    attempts        INTEGER      NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_notification_status CHECK (status IN ('QUEUED', 'SENDING', 'SENT', 'FAILED', 'SUPPRESSED'))
);

CREATE INDEX idx_notifications_due ON notification_requests (scheduled_for) WHERE status = 'QUEUED';

CREATE TABLE notification_deliveries (
    id             UUID PRIMARY KEY,
    request_id     UUID        NOT NULL REFERENCES notification_requests (id) ON DELETE CASCADE,
    provider       VARCHAR(60) NOT NULL,
    provider_reference VARCHAR(150),
    delivered_at   TIMESTAMPTZ,
    failure_reason VARCHAR(400)
);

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

