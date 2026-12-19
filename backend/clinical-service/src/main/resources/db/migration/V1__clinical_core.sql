CREATE TABLE encounters (
    id                   UUID PRIMARY KEY,
    organization_id      UUID         NOT NULL,
    facility_id          UUID         NOT NULL,
    patient_id           UUID         NOT NULL,
    appointment_id       UUID,
    clinician_id         UUID         NOT NULL,
    encounter_type       VARCHAR(30)  NOT NULL,
    status               VARCHAR(30)  NOT NULL DEFAULT 'IN_PROGRESS',
    presenting_complaint VARCHAR(500),
    started_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    ended_at             TIMESTAMPTZ,
    signed_at            TIMESTAMPTZ,
    signed_by            UUID,
    version              BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_encounter_status CHECK (status IN ('IN_PROGRESS', 'SIGNED', 'CANCELLED')),
    CONSTRAINT chk_signed_has_signer CHECK (
        (status <> 'SIGNED') OR (signed_by IS NOT NULL AND signed_at IS NOT NULL))
);

CREATE INDEX idx_encounters_patient ON encounters (organization_id, patient_id, started_at DESC);
CREATE INDEX idx_encounters_clinician_open ON encounters (organization_id, clinician_id)
    WHERE status = 'IN_PROGRESS';

CREATE TABLE clinical_notes (
    id               UUID PRIMARY KEY,
    encounter_id     UUID        NOT NULL REFERENCES encounters (id),
    organization_id  UUID        NOT NULL,
    note_type        VARCHAR(40) NOT NULL,
    content          TEXT        NOT NULL,
    note_version     INTEGER     NOT NULL DEFAULT 1,
    supersedes_id    UUID REFERENCES clinical_notes (id),
    author_id        UUID        NOT NULL,
    ai_assisted      BOOLEAN     NOT NULL DEFAULT FALSE,
    ai_model_version VARCHAR(80),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_notes_encounter ON clinical_notes (encounter_id, created_at);

-- A note is never updated or deleted. A correction inserts a new version.
CREATE RULE clinical_notes_no_delete AS ON DELETE TO clinical_notes DO INSTEAD NOTHING;

CREATE TABLE diagnoses (
    id              UUID PRIMARY KEY,
    encounter_id    UUID         NOT NULL REFERENCES encounters (id),
    organization_id UUID         NOT NULL,
    coding_system   VARCHAR(40)  NOT NULL DEFAULT 'ICD-11',
    diagnosis_code  VARCHAR(40)  NOT NULL,
    diagnosis_name  VARCHAR(255) NOT NULL,
    rank            VARCHAR(30)  NOT NULL DEFAULT 'PRIMARY',
    recorded_by     UUID         NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_diagnoses_encounter ON diagnoses (encounter_id);
CREATE INDEX idx_diagnoses_code ON diagnoses (organization_id, diagnosis_code);

CREATE TABLE vital_signs (
    id                UUID PRIMARY KEY,
    encounter_id      UUID           NOT NULL REFERENCES encounters (id),
    patient_id        UUID           NOT NULL,
    organization_id   UUID           NOT NULL,
    measurement_type  VARCHAR(40)    NOT NULL,
    measurement_value NUMERIC(12, 4) NOT NULL,
    unit              VARCHAR(30)    NOT NULL,
    abnormal_flag     VARCHAR(20),
    measured_at       TIMESTAMPTZ    NOT NULL,
    recorded_by       UUID           NOT NULL
);

CREATE INDEX idx_vitals_patient ON vital_signs (organization_id, patient_id, measured_at DESC);
CREATE INDEX idx_vitals_encounter ON vital_signs (encounter_id, measured_at DESC);

CREATE TABLE patient_allergies (
    id              UUID PRIMARY KEY,
    patient_id      UUID         NOT NULL,
    organization_id UUID         NOT NULL,
    substance       VARCHAR(160) NOT NULL,
    substance_class VARCHAR(80),
    reaction        VARCHAR(255),
    severity        VARCHAR(30)  NOT NULL,
    recorded_by     UUID         NOT NULL,
    recorded_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT chk_allergy_severity CHECK (severity IN ('MILD', 'MODERATE', 'SEVERE', 'ANAPHYLAXIS'))
);

CREATE INDEX idx_allergies_patient ON patient_allergies (organization_id, patient_id) WHERE active;

CREATE TABLE clinical_orders (
    id              UUID PRIMARY KEY,
    encounter_id    UUID         NOT NULL REFERENCES encounters (id),
    patient_id      UUID         NOT NULL,
    organization_id UUID         NOT NULL,
    facility_id     UUID         NOT NULL,
    order_type      VARCHAR(30)  NOT NULL,
    item_code       VARCHAR(60)  NOT NULL,
    item_name       VARCHAR(255) NOT NULL,
    instructions    VARCHAR(500),
    priority        VARCHAR(20)  NOT NULL DEFAULT 'ROUTINE',
    status          VARCHAR(30)  NOT NULL DEFAULT 'PLACED',
    ordered_by      UUID         NOT NULL,
    ordered_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    override_reason VARCHAR(500),
    CONSTRAINT chk_order_type CHECK (order_type IN
        ('LABORATORY', 'IMAGING', 'MEDICATION', 'PROCEDURE', 'REFERRAL', 'NURSING_TASK')),
    CONSTRAINT chk_order_priority CHECK (priority IN ('ROUTINE', 'URGENT', 'STAT'))
);

CREATE INDEX idx_orders_encounter ON clinical_orders (encounter_id);
CREATE INDEX idx_orders_open ON clinical_orders (organization_id, facility_id, order_type)
    WHERE status IN ('PLACED', 'IN_PROGRESS');

CREATE TABLE referrals (
    id              UUID PRIMARY KEY,
    encounter_id    UUID        NOT NULL REFERENCES encounters (id),
    organization_id UUID        NOT NULL,
    to_facility_id  UUID,
    to_external     VARCHAR(255),
    speciality      VARCHAR(120),
    reason          TEXT        NOT NULL,
    urgency         VARCHAR(20) NOT NULL DEFAULT 'ROUTINE',
    created_by      UUID        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE discharge_summaries (
    id              UUID PRIMARY KEY,
    encounter_id    UUID        NOT NULL REFERENCES encounters (id),
    organization_id UUID        NOT NULL,
    admission_id    UUID,
    content         TEXT        NOT NULL,
    signed_by       UUID,
    signed_at       TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE processed_event (
    event_id     UUID PRIMARY KEY,
    event_type   VARCHAR(120) NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT NOW()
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
