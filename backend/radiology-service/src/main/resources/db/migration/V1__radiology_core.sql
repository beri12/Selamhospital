-- Radiology: the examinations offered, and each examination from the doctor's
-- order to the signed report. Images stay in the PACS; only their identifiers
-- and counts are kept here.

-- What can be ordered. modality is the DICOM modality code (CT, MR, DX, CR,
-- US, MG, XA, NM, PT, RF), which is what the scanner and the PACS use.
CREATE TABLE imaging_procedures (
    id               UUID PRIMARY KEY,
    organization_id  UUID         NOT NULL,
    code             VARCHAR(60)  NOT NULL,
    name             VARCHAR(255) NOT NULL,
    modality         VARCHAR(4)   NOT NULL,
    body_part        VARCHAR(80),
    contrast         VARCHAR(10)  NOT NULL,
    duration_minutes INTEGER      NOT NULL,
    preparation      VARCHAR(1000),
    active           BOOLEAN      NOT NULL DEFAULT TRUE,
    version          BIGINT       NOT NULL DEFAULT 0,
    updated_at       TIMESTAMPTZ  NOT NULL,
    updated_by       UUID         NOT NULL,
    CONSTRAINT uq_imaging_procedure_code UNIQUE (organization_id, code),
    CONSTRAINT chk_procedure_modality CHECK (modality IN ('CT', 'MR', 'DX', 'CR', 'US', 'MG', 'XA', 'NM', 'PT', 'RF')),
    CONSTRAINT chk_procedure_contrast CHECK (contrast IN ('NONE', 'OPTIONAL', 'REQUIRED')),
    CONSTRAINT chk_procedure_duration CHECK (duration_minutes BETWEEN 1 AND 600)
);

CREATE TABLE imaging_exams (
    id                       UUID PRIMARY KEY,
    organization_id          UUID         NOT NULL,
    facility_id              UUID         NOT NULL,
    patient_id               UUID         NOT NULL,
    encounter_id             UUID         NOT NULL,
    clinical_order_id        UUID         NOT NULL,
    procedure_id             UUID,
    procedure_code           VARCHAR(60)  NOT NULL,
    procedure_name           VARCHAR(255) NOT NULL,
    modality                 VARCHAR(4),
    contrast                 VARCHAR(10),
    priority                 VARCHAR(20)  NOT NULL,
    status                   VARCHAR(20)  NOT NULL,
    refused_reason           VARCHAR(500),
    ordered_at               TIMESTAMPTZ  NOT NULL,
    ordered_by               UUID         NOT NULL,
    ordered_by_name          VARCHAR(160),
    -- Ties the images to this exam: the modality and the PACS carry it.
    accession_number         VARCHAR(16),
    scheduled_at             TIMESTAMPTZ,
    room                     VARCHAR(60),
    scheduled_by             UUID,
    scheduled_by_name        VARCHAR(160),
    arrived_at               TIMESTAMPTZ,
    arrived_by               UUID,
    arrived_by_name          VARCHAR(160),
    started_at               TIMESTAMPTZ,
    started_by               UUID,
    started_by_name          VARCHAR(160),
    completed_at             TIMESTAMPTZ,
    completed_by             UUID,
    completed_by_name        VARCHAR(160),
    study_instance_uid       VARCHAR(64),
    series_count             INTEGER,
    image_count              INTEGER,
    images_found_at          TIMESTAMPTZ,
    cancelled_at             TIMESTAMPTZ,
    cancelled_by             UUID,
    cancelled_by_name        VARCHAR(160),
    cancelled_reason         VARCHAR(500),
    reviewed_at              TIMESTAMPTZ,
    reviewed_by              UUID,
    reviewed_by_name         VARCHAR(160),
    CONSTRAINT uq_imaging_exam_order UNIQUE (clinical_order_id),
    CONSTRAINT chk_exam_priority CHECK (priority IN ('ROUTINE', 'URGENT', 'STAT')),
    CONSTRAINT chk_exam_status CHECK (status IN
        ('REFUSED', 'REQUESTED', 'SCHEDULED', 'ARRIVED', 'IN_PROGRESS', 'COMPLETED', 'REPORTED', 'CANCELLED')),
    CONSTRAINT chk_exam_accession CHECK (status IN ('REFUSED', 'REQUESTED', 'CANCELLED') OR accession_number IS NOT NULL)
);

CREATE UNIQUE INDEX uq_imaging_exam_accession ON imaging_exams (facility_id, accession_number)
    WHERE accession_number IS NOT NULL;
CREATE INDEX idx_imaging_exams_worklist ON imaging_exams (organization_id, facility_id, status, ordered_at);
CREATE INDEX idx_imaging_exams_patient ON imaging_exams (organization_id, patient_id, ordered_at DESC);
CREATE INDEX idx_imaging_exams_encounter ON imaging_exams (encounter_id);

-- One counter per facility and year, so accession numbers run without gaps
-- from concurrent scheduling.
CREATE TABLE imaging_accession_counters (
    facility_id UUID    NOT NULL,
    year        INTEGER NOT NULL,
    last_value  INTEGER NOT NULL,
    PRIMARY KEY (facility_id, year)
);

-- Contrast given for an exam: what, how much, how, and any reaction.
CREATE TABLE imaging_contrast (
    id               UUID PRIMARY KEY,
    exam_id          UUID          NOT NULL REFERENCES imaging_exams (id),
    agent            VARCHAR(120)  NOT NULL,
    dose             NUMERIC(10, 2) NOT NULL,
    unit             VARCHAR(20)   NOT NULL,
    route            VARCHAR(30)   NOT NULL,
    reaction         VARCHAR(10)   NOT NULL,
    reaction_notes   VARCHAR(1000),
    given_at         TIMESTAMPTZ   NOT NULL,
    recorded_by      UUID          NOT NULL,
    recorded_by_name VARCHAR(160),
    CONSTRAINT chk_contrast_reaction CHECK (reaction IN ('NONE', 'MILD', 'MODERATE', 'SEVERE')),
    CONSTRAINT chk_contrast_dose CHECK (dose > 0),
    CONSTRAINT chk_contrast_notes CHECK (reaction = 'NONE' OR reaction_notes IS NOT NULL)
);

CREATE INDEX idx_imaging_contrast_exam ON imaging_contrast (exam_id);

-- The report, and addenda after it is signed. A signed row is never changed.
CREATE TABLE imaging_reports (
    id              UUID PRIMARY KEY,
    exam_id         UUID          NOT NULL REFERENCES imaging_exams (id),
    kind            VARCHAR(10)   NOT NULL,
    findings        TEXT,
    impression      TEXT          NOT NULL,
    status          VARCHAR(10)   NOT NULL,
    author_id       UUID          NOT NULL,
    author_name     VARCHAR(160),
    created_at      TIMESTAMPTZ   NOT NULL,
    updated_at      TIMESTAMPTZ   NOT NULL,
    signed_at       TIMESTAMPTZ,
    version         BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT chk_report_kind CHECK (kind IN ('REPORT', 'ADDENDUM')),
    CONSTRAINT chk_report_status CHECK (status IN ('DRAFT', 'SIGNED')),
    CONSTRAINT chk_report_signed CHECK ((status = 'SIGNED') = (signed_at IS NOT NULL))
);

CREATE UNIQUE INDEX uq_imaging_report_one ON imaging_reports (exam_id) WHERE kind = 'REPORT';
CREATE INDEX idx_imaging_reports_exam ON imaging_reports (exam_id, created_at);

-- A copy of the organisation's facilities, from selam.facility: the code goes
-- into accession numbers, and the time zone decides the year.
CREATE TABLE facility_reference (
    facility_id        UUID PRIMARY KEY,
    organization_id    UUID         NOT NULL,
    parent_id          UUID,
    code               VARCHAR(40)  NOT NULL,
    name               VARCHAR(160) NOT NULL,
    type               VARCHAR(40)  NOT NULL,
    status             VARCHAR(20)  NOT NULL,
    time_zone          VARCHAR(60),
    source_occurred_at TIMESTAMPTZ  NOT NULL,
    received_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_facility_reference_code UNIQUE (organization_id, code)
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
