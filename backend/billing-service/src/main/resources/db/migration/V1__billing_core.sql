CREATE TABLE service_catalog (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    code            VARCHAR(80)  NOT NULL,
    name            VARCHAR(255) NOT NULL,
    category        VARCHAR(60)  NOT NULL,
    tax_exempt      BOOLEAN      NOT NULL DEFAULT TRUE,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT uq_service_code UNIQUE (organization_id, code)
);

CREATE TABLE price_lists (
    id              UUID PRIMARY KEY,
    organization_id UUID        NOT NULL,
    facility_id     UUID,
    name            VARCHAR(120) NOT NULL,
    currency        CHAR(3)     NOT NULL DEFAULT 'ETB',
    valid_from      DATE        NOT NULL,
    valid_to        DATE
);

CREATE TABLE price_list_items (
    id            UUID PRIMARY KEY,
    price_list_id UUID           NOT NULL REFERENCES price_lists (id) ON DELETE CASCADE,
    service_id    UUID           NOT NULL REFERENCES service_catalog (id),
    unit_price    NUMERIC(19, 4) NOT NULL,
    CONSTRAINT uq_price_item UNIQUE (price_list_id, service_id),
    CONSTRAINT chk_price_not_negative CHECK (unit_price >= 0)
);

CREATE TABLE invoices (
    id              UUID PRIMARY KEY,
    organization_id UUID           NOT NULL,
    facility_id     UUID           NOT NULL,
    patient_id      UUID           NOT NULL,
    encounter_id    UUID,
    invoice_number  VARCHAR(60)    NOT NULL,
    currency        CHAR(3)        NOT NULL DEFAULT 'ETB',
    subtotal        NUMERIC(19, 4) NOT NULL DEFAULT 0,
    covered_total   NUMERIC(19, 4) NOT NULL DEFAULT 0,
    tax_total       NUMERIC(19, 4) NOT NULL DEFAULT 0,
    discount_total  NUMERIC(19, 4) NOT NULL DEFAULT 0,
    patient_total   NUMERIC(19, 4) NOT NULL DEFAULT 0,
    paid_total      NUMERIC(19, 4) NOT NULL DEFAULT 0,
    status          VARCHAR(30)    NOT NULL DEFAULT 'OPEN',
    issued_at       TIMESTAMPTZ,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    version         BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_invoice_number UNIQUE (facility_id, invoice_number),
    CONSTRAINT chk_invoice_status CHECK (status IN ('OPEN', 'ISSUED', 'PART_PAID', 'PAID', 'VOID')),
    CONSTRAINT chk_paid_not_over CHECK (paid_total <= patient_total + 0.0001)
);

CREATE INDEX idx_invoices_open ON invoices (organization_id, facility_id, status)
    WHERE status IN ('OPEN', 'ISSUED', 'PART_PAID');

CREATE TABLE invoice_lines (
    id              UUID PRIMARY KEY,
    invoice_id      UUID           NOT NULL REFERENCES invoices (id) ON DELETE CASCADE,
    service_code    VARCHAR(80)    NOT NULL,
    description     VARCHAR(255)   NOT NULL,
    source_type     VARCHAR(40),
    source_id       UUID,
    quantity        NUMERIC(14, 3) NOT NULL,
    unit_price      NUMERIC(19, 4) NOT NULL,
    line_total      NUMERIC(19, 4) NOT NULL,
    covered_amount  NUMERIC(19, 4) NOT NULL DEFAULT 0,
    discount_amount NUMERIC(19, 4) NOT NULL DEFAULT 0,
    tax_amount      NUMERIC(19, 4) NOT NULL DEFAULT 0
);

-- One charge per source. A repeated event cannot bill the same order twice.
CREATE UNIQUE INDEX uq_invoice_line_source ON invoice_lines (source_type, source_id)
    WHERE source_id IS NOT NULL;

CREATE TABLE payments (
    id                 UUID PRIMARY KEY,
    invoice_id         UUID           NOT NULL REFERENCES invoices (id),
    organization_id    UUID           NOT NULL,
    facility_id        UUID           NOT NULL,
    payment_method     VARCHAR(40)    NOT NULL,
    provider_reference VARCHAR(150),
    idempotency_key    VARCHAR(120)   NOT NULL,
    amount             NUMERIC(19, 4) NOT NULL,
    currency           CHAR(3)        NOT NULL DEFAULT 'ETB',
    status             VARCHAR(30)    NOT NULL,
    cash_register_id   UUID,
    taken_by           UUID,
    paid_at            TIMESTAMPTZ,
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_payment_idempotency UNIQUE (idempotency_key),
    CONSTRAINT chk_payment_positive CHECK (amount > 0),
    CONSTRAINT chk_payment_status CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'REVERSED', 'UNAVAILABLE'))
);

CREATE TABLE refunds (
    id          UUID PRIMARY KEY,
    payment_id  UUID           NOT NULL REFERENCES payments (id),
    amount      NUMERIC(19, 4) NOT NULL,
    reason      VARCHAR(500)   NOT NULL,
    approved_by UUID           NOT NULL,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_refund_positive CHECK (amount > 0)
);

CREATE TABLE cash_registers (
    id            UUID PRIMARY KEY,
    facility_id   UUID           NOT NULL,
    counter_name  VARCHAR(60)    NOT NULL,
    opened_by     UUID           NOT NULL,
    opening_float NUMERIC(19, 4) NOT NULL,
    opened_at     TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    closed_by     UUID,
    counted_cash  NUMERIC(19, 4),
    expected_cash NUMERIC(19, 4),
    variance      NUMERIC(19, 4),
    closed_at     TIMESTAMPTZ
);

CREATE TABLE accounts (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    code            VARCHAR(40)  NOT NULL,
    name            VARCHAR(160) NOT NULL,
    account_type    VARCHAR(30)  NOT NULL,
    CONSTRAINT uq_account_code UNIQUE (organization_id, code),
    CONSTRAINT chk_account_type CHECK (account_type IN ('ASSET', 'LIABILITY', 'EQUITY', 'REVENUE', 'EXPENSE'))
);

CREATE TABLE journal_entries (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    facility_id     UUID         NOT NULL,
    entry_date      DATE         NOT NULL,
    description     VARCHAR(255) NOT NULL,
    source_type     VARCHAR(40),
    source_id       UUID,
    posted_by       UUID,
    posted_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE journal_entry_lines (
    id               UUID PRIMARY KEY,
    journal_entry_id UUID           NOT NULL REFERENCES journal_entries (id) ON DELETE CASCADE,
    account_id       UUID           NOT NULL REFERENCES accounts (id),
    debit            NUMERIC(19, 4) NOT NULL DEFAULT 0,
    credit           NUMERIC(19, 4) NOT NULL DEFAULT 0,
    CONSTRAINT chk_one_side_only CHECK ((debit = 0) <> (credit = 0))
);

-- Double entry is enforced, not assumed. A journal that does not balance is rejected.
CREATE OR REPLACE FUNCTION assert_journal_balanced() RETURNS TRIGGER AS $$
DECLARE
    total_debit NUMERIC(19, 4);
    total_credit NUMERIC(19, 4);
BEGIN
    SELECT COALESCE(SUM(debit), 0), COALESCE(SUM(credit), 0)
      INTO total_debit, total_credit
      FROM journal_entry_lines
     WHERE journal_entry_id = NEW.journal_entry_id;

    IF total_debit <> total_credit THEN
        RAISE EXCEPTION 'Journal entry % does not balance, debit % credit %',
            NEW.journal_entry_id, total_debit, total_credit;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_journal_balanced
    AFTER INSERT OR UPDATE ON journal_entry_lines
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION assert_journal_balanced();

CREATE TABLE financial_periods (
    id              UUID PRIMARY KEY,
    organization_id UUID        NOT NULL,
    period_start    DATE        NOT NULL,
    period_end      DATE        NOT NULL,
    closed          BOOLEAN     NOT NULL DEFAULT FALSE,
    closed_by       UUID,
    closed_at       TIMESTAMPTZ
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

