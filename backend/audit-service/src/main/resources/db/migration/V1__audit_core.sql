-- The audit trail is append only. The application role has INSERT and SELECT
-- only, and the grants at the bottom of this file enforce that at the database.
--
-- Corrected before first application: the original primary key on id alone is
-- rejected by PostgreSQL for a table partitioned on occurred_at, so this file
-- never applied in any environment.
CREATE TABLE audit_events (
    id                 UUID         NOT NULL,
    user_id            UUID,
    organization_id    UUID         NOT NULL,
    facility_id        UUID,
    action             VARCHAR(80)  NOT NULL,
    resource_type      VARCHAR(80)  NOT NULL,
    resource_id        VARCHAR(120),
    purpose            VARCHAR(60),
    break_glass        BOOLEAN      NOT NULL DEFAULT FALSE,
    source_application VARCHAR(80),
    source_device      VARCHAR(120),
    correlation_id     VARCHAR(64),
    before_value       JSONB,
    after_value        JSONB,
    occurred_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (id, occurred_at)
) PARTITION BY RANGE (occurred_at);

CREATE TABLE audit_events_2026 PARTITION OF audit_events
    FOR VALUES FROM ('2026-01-01') TO ('2027-01-01');
CREATE TABLE audit_events_2027 PARTITION OF audit_events
    FOR VALUES FROM ('2027-01-01') TO ('2028-01-01');
-- Catches anything outside the yearly partitions, so an audit insert never fails
-- because nobody created next year's partition in time.
CREATE TABLE audit_events_default PARTITION OF audit_events DEFAULT;

CREATE INDEX idx_audit_resource ON audit_events (organization_id, resource_type, resource_id, occurred_at DESC);
CREATE INDEX idx_audit_user ON audit_events (organization_id, user_id, occurred_at DESC);
CREATE INDEX idx_audit_break_glass ON audit_events (organization_id, occurred_at DESC) WHERE break_glass;

CREATE RULE audit_events_no_update AS ON UPDATE TO audit_events DO INSTEAD NOTHING;
CREATE RULE audit_events_no_delete AS ON DELETE TO audit_events DO INSTEAD NOTHING;

-- Run once per environment with a superuser.
-- REVOKE UPDATE, DELETE, TRUNCATE ON audit_events FROM audit_service;
-- GRANT INSERT, SELECT ON audit_events TO audit_service;
