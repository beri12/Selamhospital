CREATE TABLE wards (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    facility_id     UUID         NOT NULL,
    name            VARCHAR(120) NOT NULL,
    ward_type       VARCHAR(40)  NOT NULL,
    floor           VARCHAR(20),
    CONSTRAINT chk_ward_type CHECK (ward_type IN
        ('MEDICAL', 'SURGICAL', 'MATERNITY', 'PAEDIATRIC', 'ICU', 'ISOLATION', 'RECOVERY'))
);

CREATE TABLE beds (
    id          UUID PRIMARY KEY,
    ward_id     UUID        NOT NULL REFERENCES wards (id),
    facility_id UUID        NOT NULL,
    label       VARCHAR(20) NOT NULL,
    bay         VARCHAR(40),
    status      VARCHAR(30) NOT NULL DEFAULT 'FREE',
    CONSTRAINT uq_bed UNIQUE (ward_id, label),
    CONSTRAINT chk_bed_status CHECK (status IN ('FREE', 'OCCUPIED', 'CLEANING', 'ISOLATION', 'OUT_OF_SERVICE'))
);

CREATE INDEX idx_beds_free ON beds (facility_id, ward_id) WHERE status = 'FREE';

CREATE TABLE admission_requests (
    id              UUID PRIMARY KEY,
    organization_id UUID        NOT NULL,
    facility_id     UUID        NOT NULL,
    patient_id      UUID        NOT NULL,
    encounter_id    UUID,
    requested_by    UUID        NOT NULL,
    ward_type       VARCHAR(40) NOT NULL,
    urgency         VARCHAR(20) NOT NULL DEFAULT 'ROUTINE',
    reason          TEXT        NOT NULL,
    status          VARCHAR(30) NOT NULL DEFAULT 'WAITING',
    requested_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_request_status CHECK (status IN ('WAITING', 'ALLOCATED', 'DEFERRED', 'CANCELLED'))
);

CREATE TABLE admissions (
    id                  UUID PRIMARY KEY,
    organization_id     UUID        NOT NULL,
    facility_id         UUID        NOT NULL,
    patient_id          UUID        NOT NULL,
    admission_request_id UUID REFERENCES admission_requests (id),
    attending_doctor_id UUID        NOT NULL,
    admission_type      VARCHAR(40) NOT NULL,
    admission_date      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    discharge_date      TIMESTAMPTZ,
    discharge_summary_signed BOOLEAN NOT NULL DEFAULT FALSE,
    final_invoice_settled    BOOLEAN NOT NULL DEFAULT FALSE,
    status              VARCHAR(30) NOT NULL DEFAULT 'ADMITTED',
    CONSTRAINT chk_admission_status CHECK (status IN ('ADMITTED', 'DISCHARGE_PLANNED', 'DISCHARGED', 'TRANSFERRED')),
    -- A bed is only released once the summary is signed and the bill is settled.
    CONSTRAINT chk_discharge_requirements CHECK (
        status <> 'DISCHARGED'
        OR (discharge_summary_signed AND final_invoice_settled AND discharge_date IS NOT NULL))
);

CREATE INDEX idx_admissions_current ON admissions (organization_id, facility_id)
    WHERE status IN ('ADMITTED', 'DISCHARGE_PLANNED');

CREATE TABLE bed_assignments (
    id           UUID PRIMARY KEY,
    admission_id UUID        NOT NULL REFERENCES admissions (id),
    ward_id      UUID        NOT NULL REFERENCES wards (id),
    bed_id       UUID        NOT NULL REFERENCES beds (id),
    assigned_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    released_at  TIMESTAMPTZ,
    assigned_by  UUID        NOT NULL
);

-- One live assignment per bed at a time.
CREATE UNIQUE INDEX uq_bed_live_assignment ON bed_assignments (bed_id) WHERE released_at IS NULL;
-- And one live bed per admission.
CREATE UNIQUE INDEX uq_admission_live_bed ON bed_assignments (admission_id) WHERE released_at IS NULL;

CREATE TABLE bed_transfers (
    id           UUID PRIMARY KEY,
    admission_id UUID        NOT NULL REFERENCES admissions (id),
    from_bed_id  UUID        NOT NULL REFERENCES beds (id),
    to_bed_id    UUID        NOT NULL REFERENCES beds (id),
    reason       VARCHAR(400) NOT NULL,
    transferred_by UUID      NOT NULL,
    transferred_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE nursing_assignments (
    id           UUID PRIMARY KEY,
    admission_id UUID        NOT NULL REFERENCES admissions (id),
    nurse_id     UUID        NOT NULL,
    shift_date   DATE        NOT NULL,
    shift        VARCHAR(20) NOT NULL,
    CONSTRAINT uq_nursing_assignment UNIQUE (admission_id, shift_date, shift)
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

