CREATE TABLE lab_test_catalog (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    code            VARCHAR(60)  NOT NULL,
    name            VARCHAR(255) NOT NULL,
    specimen_type   VARCHAR(60)  NOT NULL,
    department      VARCHAR(60)  NOT NULL,
    turnaround_minutes INTEGER   NOT NULL DEFAULT 60,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT uq_lab_code UNIQUE (organization_id, code)
);

CREATE TABLE lab_reference_ranges (
    id            UUID PRIMARY KEY,
    analyte_code  VARCHAR(60)    NOT NULL,
    sex           VARCHAR(20),
    age_low_years INTEGER,
    age_high_years INTEGER,
    reference_low  NUMERIC(14, 4),
    reference_high NUMERIC(14, 4),
    panic_low      NUMERIC(14, 4),
    panic_high     NUMERIC(14, 4),
    unit           VARCHAR(40)   NOT NULL
);

CREATE TABLE lab_orders (
    id                    UUID PRIMARY KEY,
    organization_id       UUID         NOT NULL,
    facility_id           UUID         NOT NULL,
    patient_id            UUID         NOT NULL,
    encounter_id          UUID         NOT NULL,
    clinical_order_id     UUID,
    ordering_clinician_id UUID         NOT NULL,
    panel_code            VARCHAR(60)  NOT NULL,
    panel_name            VARCHAR(255) NOT NULL,
    priority              VARCHAR(20)  NOT NULL DEFAULT 'ROUTINE',
    status                VARCHAR(30)  NOT NULL DEFAULT 'AWAITING_COLLECTION',
    ordered_at            TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_lab_orders_worklist ON lab_orders (organization_id, facility_id, status, ordered_at);

CREATE TABLE lab_samples (
    id               UUID PRIMARY KEY,
    lab_order_id     UUID         NOT NULL REFERENCES lab_orders (id),
    organization_id  UUID         NOT NULL,
    barcode          VARCHAR(100) NOT NULL UNIQUE,
    sample_type      VARCHAR(60)  NOT NULL,
    collected_at     TIMESTAMPTZ,
    collected_by     UUID,
    received_at      TIMESTAMPTZ,
    status           VARCHAR(30)  NOT NULL DEFAULT 'LABELLED',
    rejection_reason VARCHAR(255),
    CONSTRAINT chk_sample_status CHECK (status IN
        ('LABELLED', 'COLLECTED', 'RECEIVED', 'IN_PROGRESS', 'COMPLETED', 'REJECTED'))
);

CREATE TABLE lab_results (
    id                 UUID PRIMARY KEY,
    lab_order_id       UUID         NOT NULL REFERENCES lab_orders (id),
    organization_id    UUID         NOT NULL,
    analyte_code       VARCHAR(60)  NOT NULL,
    analyte_name       VARCHAR(160) NOT NULL,
    numeric_value      NUMERIC(14, 4),
    text_value         VARCHAR(500),
    unit               VARCHAR(40),
    reference_low      NUMERIC(14, 4),
    reference_high     NUMERIC(14, 4),
    abnormal_flag      VARCHAR(20),
    status             VARCHAR(30)  NOT NULL DEFAULT 'ENTERED',
    entered_by         UUID,
    entered_at         TIMESTAMPTZ,
    verified_by        UUID,
    verified_at        TIMESTAMPTZ,
    critical_called_at TIMESTAMPTZ,
    critical_called_to VARCHAR(160),
    source             VARCHAR(30)  NOT NULL DEFAULT 'MANUAL',
    -- A panic value cannot be released until the call has been recorded.
    CONSTRAINT chk_panic_called CHECK (
        abnormal_flag NOT IN ('PANIC_LOW', 'PANIC_HIGH')
        OR status <> 'VERIFIED'
        OR critical_called_at IS NOT NULL),
    -- A panic value cannot be verified by the person who entered it.
    CONSTRAINT chk_panic_second_person CHECK (
        abnormal_flag NOT IN ('PANIC_LOW', 'PANIC_HIGH')
        OR verified_by IS NULL
        OR verified_by <> entered_by)
);

CREATE INDEX idx_lab_results_order ON lab_results (lab_order_id);
CREATE INDEX idx_lab_results_to_verify ON lab_results (organization_id, status) WHERE status = 'ENTERED';

CREATE TABLE lab_equipment (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    facility_id     UUID         NOT NULL,
    name            VARCHAR(160) NOT NULL,
    protocol        VARCHAR(40)  NOT NULL,
    connection      VARCHAR(255),
    status          VARCHAR(30)  NOT NULL DEFAULT 'ONLINE',
    last_message_at TIMESTAMPTZ,
    CONSTRAINT chk_protocol CHECK (protocol IN ('HL7_V2', 'ASTM', 'VENDOR_API', 'FILE_DROP'))
);

CREATE TABLE lab_quality_controls (
    id            UUID PRIMARY KEY,
    equipment_id  UUID         NOT NULL REFERENCES lab_equipment (id),
    analyte_code  VARCHAR(60)  NOT NULL,
    level         VARCHAR(20)  NOT NULL,
    expected_mean NUMERIC(14, 4) NOT NULL,
    expected_sd   NUMERIC(14, 4) NOT NULL,
    measured      NUMERIC(14, 4) NOT NULL,
    passed        BOOLEAN      NOT NULL,
    run_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    run_by        UUID
);

CREATE INDEX idx_qc_recent ON lab_quality_controls (equipment_id, analyte_code, run_at DESC);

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

