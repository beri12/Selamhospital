-- Inpatients, from the admission service's events. A patient admitted here,
-- or discharged in the last hours, is under the facility's inpatient care
-- team, as a patient with a live queue ticket is under its outpatient team.
CREATE TABLE patient_stays (
    admission_id     UUID PRIMARY KEY,
    organization_id  UUID        NOT NULL,
    facility_id      UUID        NOT NULL,
    patient_id       UUID        NOT NULL,
    status           VARCHAR(20) NOT NULL,
    updated_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_stay_status CHECK (status IN ('ADMITTED', 'DISCHARGED'))
);

CREATE INDEX idx_stays_patient ON patient_stays (organization_id, facility_id, patient_id, updated_at DESC);
