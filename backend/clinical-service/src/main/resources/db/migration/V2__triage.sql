-- Triage: the nurse's first assessment of a patient who has arrived, before
-- the consultation. The level is the nurse's decision; the service never
-- works one out.

-- From selam.facility, kept by the shared consumer (common/.../facility).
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

CREATE TABLE triage_assessments (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL,
    facility_id      UUID          NOT NULL,
    patient_id       UUID          NOT NULL,
    -- The queue ticket and appointment it was recorded against, when there was one.
    queue_ticket_id  UUID,
    appointment_id   UUID,
    chief_complaint  VARCHAR(500)  NOT NULL,
    triage_level     VARCHAR(10)   NOT NULL,
    pain_score       SMALLINT,
    notes            VARCHAR(2000),
    -- Whether the adult reference bands were applied to flag the vital signs.
    adult_bands      BOOLEAN       NOT NULL,
    assessed_by      UUID          NOT NULL,
    assessed_by_name VARCHAR(160),
    assessed_at      TIMESTAMPTZ   NOT NULL,
    CONSTRAINT chk_triage_level CHECK (triage_level IN ('RED', 'ORANGE', 'YELLOW', 'GREEN', 'BLUE')),
    CONSTRAINT chk_pain_score CHECK (pain_score IS NULL OR pain_score BETWEEN 0 AND 10)
);

CREATE INDEX idx_triage_patient ON triage_assessments (organization_id, facility_id, patient_id, assessed_at DESC);
CREATE INDEX idx_triage_ticket ON triage_assessments (queue_ticket_id) WHERE queue_ticket_id IS NOT NULL;

-- An assessment is a clinical record: it is never changed or removed. A
-- reassessment is a new row, and the latest one stands.
CREATE FUNCTION triage_assessments_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'triage assessments are append only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER triage_assessments_no_change
    BEFORE UPDATE OR DELETE ON triage_assessments
    FOR EACH ROW EXECUTE FUNCTION triage_assessments_append_only();

-- Vital signs taken at triage sit with the assessment, not with an encounter,
-- so the doctor later sees one history of a patient's vitals.
ALTER TABLE vital_signs ALTER COLUMN encounter_id DROP NOT NULL;
ALTER TABLE vital_signs ADD COLUMN triage_id UUID REFERENCES triage_assessments (id);
ALTER TABLE vital_signs ADD CONSTRAINT chk_vital_owner CHECK (encounter_id IS NOT NULL OR triage_id IS NOT NULL);
CREATE INDEX idx_vitals_triage ON vital_signs (triage_id) WHERE triage_id IS NOT NULL;
