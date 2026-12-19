CREATE TABLE medicines (
    id               UUID PRIMARY KEY,
    organization_id  UUID         NOT NULL,
    generic_name     VARCHAR(255) NOT NULL,
    brand_name       VARCHAR(255),
    drug_class       VARCHAR(80),
    dosage_form      VARCHAR(80),
    strength         VARCHAR(80),
    unit_of_issue    VARCHAR(40)  NOT NULL DEFAULT 'TABLET',
    barcode          VARCHAR(100),
    controlled       BOOLEAN      NOT NULL DEFAULT FALSE,
    status           VARCHAR(30)  NOT NULL DEFAULT 'ACTIVE',
    CONSTRAINT uq_medicine UNIQUE (organization_id, generic_name, strength, dosage_form)
);

CREATE INDEX idx_medicines_class ON medicines (organization_id, drug_class);

CREATE TABLE medicine_batches (
    id             UUID PRIMARY KEY,
    medicine_id    UUID         NOT NULL REFERENCES medicines (id),
    organization_id UUID        NOT NULL,
    batch_number   VARCHAR(100) NOT NULL,
    expiry_date    DATE         NOT NULL,
    purchase_price NUMERIC(19, 4),
    selling_price  NUMERIC(19, 4) NOT NULL,
    status         VARCHAR(30)  NOT NULL DEFAULT 'ACTIVE',
    CONSTRAINT uq_batch UNIQUE (medicine_id, batch_number),
    CONSTRAINT chk_batch_status CHECK (status IN ('ACTIVE', 'QUARANTINED', 'RECALLED', 'EXPIRED'))
);

CREATE INDEX idx_batches_expiry ON medicine_batches (organization_id, expiry_date) WHERE status = 'ACTIVE';

CREATE TABLE pharmacy_stocks (
    id                UUID PRIMARY KEY,
    facility_id       UUID           NOT NULL,
    warehouse_id      UUID           NOT NULL,
    medicine_batch_id UUID           NOT NULL REFERENCES medicine_batches (id),
    quantity_available NUMERIC(14, 3) NOT NULL DEFAULT 0,
    quantity_reserved  NUMERIC(14, 3) NOT NULL DEFAULT 0,
    reorder_level      NUMERIC(14, 3) NOT NULL DEFAULT 0,
    updated_at         TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    version            BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_stock UNIQUE (facility_id, warehouse_id, medicine_batch_id),
    CONSTRAINT chk_stock_not_negative CHECK (quantity_available >= 0 AND quantity_reserved >= 0),
    CONSTRAINT chk_reserved_within_available CHECK (quantity_reserved <= quantity_available)
);

CREATE TABLE prescriptions (
    id              UUID PRIMARY KEY,
    organization_id UUID        NOT NULL,
    facility_id     UUID        NOT NULL,
    patient_id      UUID        NOT NULL,
    encounter_id    UUID        NOT NULL,
    prescriber_id   UUID        NOT NULL,
    status          VARCHAR(30) NOT NULL DEFAULT 'NEW',
    prescribed_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_prescription_status CHECK (status IN
        ('NEW', 'IN_PREPARATION', 'PARTIALLY_DISPENSED', 'DISPENSED', 'CANCELLED'))
);

CREATE INDEX idx_prescriptions_queue ON prescriptions (organization_id, facility_id, status, prescribed_at);

CREATE TABLE prescription_items (
    id              UUID PRIMARY KEY,
    prescription_id UUID           NOT NULL REFERENCES prescriptions (id) ON DELETE CASCADE,
    medicine_id     UUID           NOT NULL REFERENCES medicines (id),
    dose            VARCHAR(120)   NOT NULL,
    frequency       VARCHAR(120)   NOT NULL,
    duration_days   INTEGER,
    quantity        NUMERIC(14, 3) NOT NULL,
    instructions    VARCHAR(500),
    status          VARCHAR(30)    NOT NULL DEFAULT 'PENDING'
);

CREATE TABLE dispensing_records (
    id               UUID PRIMARY KEY,
    prescription_id  UUID        NOT NULL REFERENCES prescriptions (id),
    organization_id  UUID        NOT NULL,
    facility_id      UUID        NOT NULL,
    dispensed_by     UUID        NOT NULL,
    checked_by       UUID,
    counselled       BOOLEAN     NOT NULL DEFAULT FALSE,
    dispensed_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- A controlled medicine needs a second pharmacist to countersign.
    CONSTRAINT chk_controlled_second_check CHECK (checked_by IS NULL OR checked_by <> dispensed_by)
);

CREATE TABLE dispensing_items (
    id                   UUID PRIMARY KEY,
    dispensing_record_id UUID           NOT NULL REFERENCES dispensing_records (id) ON DELETE CASCADE,
    prescription_item_id UUID           NOT NULL REFERENCES prescription_items (id),
    medicine_batch_id    UUID           NOT NULL REFERENCES medicine_batches (id),
    quantity             NUMERIC(14, 3) NOT NULL,
    unit_price           NUMERIC(19, 4) NOT NULL,
    line_total           NUMERIC(19, 4) NOT NULL
);

CREATE TABLE stock_movements (
    id              UUID PRIMARY KEY,
    organization_id UUID           NOT NULL,
    facility_id     UUID           NOT NULL,
    medicine_batch_id UUID         NOT NULL REFERENCES medicine_batches (id),
    movement_type   VARCHAR(30)    NOT NULL,
    quantity        NUMERIC(14, 3) NOT NULL,
    reference_type  VARCHAR(40),
    reference_id    UUID,
    performed_by    UUID           NOT NULL,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_movement_type CHECK (movement_type IN
        ('RECEIPT', 'DISPENSE', 'RETURN', 'TRANSFER_IN', 'TRANSFER_OUT', 'ADJUSTMENT', 'DISPOSAL'))
);

CREATE INDEX idx_movements_batch ON stock_movements (medicine_batch_id, created_at DESC);

CREATE TABLE controlled_register (
    id              UUID PRIMARY KEY,
    organization_id UUID           NOT NULL,
    facility_id     UUID           NOT NULL,
    medicine_id     UUID           NOT NULL REFERENCES medicines (id),
    balance_before  NUMERIC(14, 3) NOT NULL,
    change          NUMERIC(14, 3) NOT NULL,
    balance_after   NUMERIC(14, 3) NOT NULL,
    reference_id    UUID,
    recorded_by     UUID           NOT NULL,
    witnessed_by    UUID           NOT NULL,
    recorded_at     TIMESTAMPTZ    NOT NULL DEFAULT NOW()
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

