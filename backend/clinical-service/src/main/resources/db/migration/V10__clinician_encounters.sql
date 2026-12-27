-- A doctor's own list of consultations, newest first.
CREATE INDEX idx_encounters_clinician ON encounters (organization_id, facility_id, clinician_id, started_at DESC);
