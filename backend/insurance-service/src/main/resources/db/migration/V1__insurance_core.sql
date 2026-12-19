CREATE TABLE insurance_companies (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    name            VARCHAR(200) NOT NULL,
    code            VARCHAR(40)  NOT NULL,
    submission_mode VARCHAR(30)  NOT NULL DEFAULT 'FILE',
    contact_email   VARCHAR(255),
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT uq_payer_code UNIQUE (organization_id, code),
    CONSTRAINT chk_submission_mode CHECK (submission_mode IN ('API', 'FILE', 'PORTAL', 'PAPER'))
);

CREATE TABLE insurance_plans (
    id            UUID PRIMARY KEY,
    company_id    UUID           NOT NULL REFERENCES insurance_companies (id),
    name          VARCHAR(160)   NOT NULL,
    coverage_percent NUMERIC(5, 2) NOT NULL DEFAULT 80,
    annual_limit  NUMERIC(19, 4),
    requires_preauthorization BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_coverage_range CHECK (coverage_percent BETWEEN 0 AND 100)
);

-- Payer rules are configuration, so a new payer never needs a code change.
CREATE TABLE coverage_rules (
    id             UUID PRIMARY KEY,
    plan_id        UUID        NOT NULL REFERENCES insurance_plans (id) ON DELETE CASCADE,
    service_code   VARCHAR(80),
    service_category VARCHAR(60),
    coverage_percent NUMERIC(5, 2),
    excluded       BOOLEAN     NOT NULL DEFAULT FALSE,
    needs_preauthorization BOOLEAN NOT NULL DEFAULT FALSE,
    note           VARCHAR(400)
);

CREATE TABLE insurance_members (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    patient_id      UUID         NOT NULL,
    plan_id         UUID         NOT NULL REFERENCES insurance_plans (id),
    member_number   VARCHAR(120) NOT NULL,
    valid_from      DATE         NOT NULL,
    valid_to        DATE,
    status          VARCHAR(30)  NOT NULL DEFAULT 'ACTIVE',
    CONSTRAINT uq_member UNIQUE (plan_id, member_number)
);

CREATE TABLE preauthorization_requests (
    id            UUID PRIMARY KEY,
    organization_id UUID       NOT NULL,
    member_id     UUID         NOT NULL REFERENCES insurance_members (id),
    service_code  VARCHAR(80)  NOT NULL,
    clinical_note TEXT         NOT NULL,
    requested_by  UUID         NOT NULL,
    requested_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    reference     VARCHAR(120),
    status        VARCHAR(30)  NOT NULL DEFAULT 'REQUESTED',
    decided_at    TIMESTAMPTZ,
    CONSTRAINT chk_preauth_status CHECK (status IN ('REQUESTED', 'APPROVED', 'REJECTED', 'EXPIRED'))
);

CREATE TABLE insurance_claims (
    id              UUID PRIMARY KEY,
    organization_id UUID           NOT NULL,
    facility_id     UUID           NOT NULL,
    claim_number    VARCHAR(60)    NOT NULL,
    member_id       UUID           NOT NULL REFERENCES insurance_members (id),
    patient_id      UUID           NOT NULL,
    invoice_id      UUID           NOT NULL,
    claimed_amount  NUMERIC(19, 4) NOT NULL,
    settled_amount  NUMERIC(19, 4) NOT NULL DEFAULT 0,
    status          VARCHAR(30)    NOT NULL DEFAULT 'DRAFT',
    rejection_code  VARCHAR(40),
    rejection_reason VARCHAR(500),
    submitted_at    TIMESTAMPTZ,
    settled_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_claim_number UNIQUE (organization_id, claim_number),
    CONSTRAINT chk_claim_status CHECK (status IN
        ('DRAFT', 'SUBMITTED', 'PART_SETTLED', 'SETTLED', 'REJECTED', 'WRITTEN_OFF')),
    CONSTRAINT chk_settled_within_claimed CHECK (settled_amount <= claimed_amount)
);

CREATE INDEX idx_claims_pipeline ON insurance_claims (organization_id, status, created_at);

CREATE TABLE claim_items (
    id            UUID PRIMARY KEY,
    claim_id      UUID           NOT NULL REFERENCES insurance_claims (id) ON DELETE CASCADE,
    service_code  VARCHAR(80)    NOT NULL,
    description   VARCHAR(255)   NOT NULL,
    claimed_amount NUMERIC(19, 4) NOT NULL,
    settled_amount NUMERIC(19, 4) NOT NULL DEFAULT 0,
    rejection_code VARCHAR(40)
);

CREATE TABLE claim_status_history (
    id         UUID PRIMARY KEY,
    claim_id   UUID        NOT NULL REFERENCES insurance_claims (id) ON DELETE CASCADE,
    from_status VARCHAR(30),
    to_status  VARCHAR(30) NOT NULL,
    changed_by UUID,
    note       VARCHAR(400),
    changed_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE claim_payments (
    id         UUID PRIMARY KEY,
    claim_id   UUID           NOT NULL REFERENCES insurance_claims (id),
    amount     NUMERIC(19, 4) NOT NULL,
    reference  VARCHAR(150),
    received_at TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    reconciled BOOLEAN        NOT NULL DEFAULT FALSE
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

