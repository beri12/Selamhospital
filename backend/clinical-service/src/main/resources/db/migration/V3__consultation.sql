-- Consultation: an outpatient encounter opened from a queue ticket, its note
-- sections, diagnoses and addenda. What is signed stays as it was signed.

ALTER TABLE encounters ADD COLUMN queue_ticket_id UUID;
ALTER TABLE encounters ADD COLUMN triage_assessment_id UUID REFERENCES triage_assessments (id);
ALTER TABLE encounters ADD COLUMN clinician_name VARCHAR(160);
ALTER TABLE encounters ADD COLUMN signed_by_name VARCHAR(160);
ALTER TABLE encounters ADD COLUMN cancelled_at TIMESTAMPTZ;
ALTER TABLE encounters ADD COLUMN cancelled_by UUID;
ALTER TABLE encounters ADD COLUMN cancel_reason VARCHAR(500);
ALTER TABLE encounters ALTER COLUMN started_at DROP DEFAULT;
ALTER TABLE encounters ADD CONSTRAINT chk_cancelled_has_reason CHECK (
    (status <> 'CANCELLED') OR (cancelled_by IS NOT NULL AND cancelled_at IS NOT NULL AND cancel_reason IS NOT NULL));

-- One consultation per queue ticket, and one open consultation per patient at a facility.
CREATE UNIQUE INDEX uq_encounter_ticket ON encounters (queue_ticket_id)
    WHERE queue_ticket_id IS NOT NULL AND status <> 'CANCELLED';
CREATE UNIQUE INDEX uq_encounter_open_patient ON encounters (organization_id, facility_id, patient_id)
    WHERE status = 'IN_PROGRESS';
CREATE INDEX idx_encounters_facility_patient ON encounters (organization_id, facility_id, patient_id, started_at DESC);

-- A signed or cancelled encounter does not change, and no encounter is deleted.
CREATE FUNCTION encounters_guard() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'encounters are never deleted';
    END IF;
    IF OLD.status <> 'IN_PROGRESS' THEN
        RAISE EXCEPTION 'encounter % is % and cannot change', OLD.id, OLD.status;
    END IF;
    IF NEW.patient_id <> OLD.patient_id OR NEW.organization_id <> OLD.organization_id
       OR NEW.facility_id <> OLD.facility_id OR NEW.clinician_id <> OLD.clinician_id THEN
        RAISE EXCEPTION 'an encounter keeps its patient, facility and clinician';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER encounters_no_change_after_close
    BEFORE UPDATE OR DELETE ON encounters
    FOR EACH ROW EXECUTE FUNCTION encounters_guard();

-- Notes: who wrote them, by name as well as id, and a section has one current version.
ALTER TABLE clinical_notes ADD COLUMN author_name VARCHAR(160);
ALTER TABLE clinical_notes ALTER COLUMN created_at DROP DEFAULT;
ALTER TABLE clinical_notes ADD CONSTRAINT chk_note_type CHECK (note_type IN
    ('HISTORY', 'EXAMINATION', 'ASSESSMENT', 'PLAN', 'PROGRESS', 'NURSING', 'DISCHARGE_SUMMARY', 'ADDENDUM'));
CREATE UNIQUE INDEX uq_note_successor ON clinical_notes (supersedes_id) WHERE supersedes_id IS NOT NULL;
CREATE UNIQUE INDEX uq_note_first_version ON clinical_notes (encounter_id, note_type)
    WHERE supersedes_id IS NULL AND note_type <> 'ADDENDUM';

-- The old rule swallowed deletes without a word. Refuse them, and updates, out loud.
DROP RULE clinical_notes_no_delete ON clinical_notes;

CREATE FUNCTION clinical_notes_guard() RETURNS trigger AS $$
DECLARE
    encounter_status VARCHAR(30);
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'clinical notes are append only';
    END IF;
    SELECT status INTO encounter_status FROM encounters WHERE id = NEW.encounter_id;
    IF NEW.note_type = 'ADDENDUM' AND encounter_status <> 'SIGNED' THEN
        RAISE EXCEPTION 'an addendum is added to a signed encounter only';
    END IF;
    IF NEW.note_type <> 'ADDENDUM' AND encounter_status <> 'IN_PROGRESS' THEN
        RAISE EXCEPTION 'encounter % is % and takes addenda only', NEW.encounter_id, encounter_status;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER clinical_notes_append_only
    BEFORE INSERT OR UPDATE OR DELETE ON clinical_notes
    FOR EACH ROW EXECUTE FUNCTION clinical_notes_guard();

-- Diagnoses: a mistaken one is withdrawn, not deleted, and only while the encounter is open.
ALTER TABLE diagnoses ADD COLUMN recorded_by_name VARCHAR(160);
ALTER TABLE diagnoses ADD COLUMN withdrawn_at TIMESTAMPTZ;
ALTER TABLE diagnoses ADD COLUMN withdrawn_by UUID;
ALTER TABLE diagnoses ALTER COLUMN created_at DROP DEFAULT;
ALTER TABLE diagnoses ALTER COLUMN coding_system DROP DEFAULT;
ALTER TABLE diagnoses ADD CONSTRAINT chk_diagnosis_rank CHECK (rank IN ('PRIMARY', 'SECONDARY'));
ALTER TABLE diagnoses ADD CONSTRAINT chk_diagnosis_system CHECK (coding_system IN ('ICD-11', 'ICD-10'));
CREATE UNIQUE INDEX uq_diagnosis_primary ON diagnoses (encounter_id)
    WHERE rank = 'PRIMARY' AND withdrawn_at IS NULL;

CREATE FUNCTION diagnoses_guard() RETURNS trigger AS $$
DECLARE
    encounter_status VARCHAR(30);
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'diagnoses are withdrawn, never deleted';
    END IF;
    SELECT status INTO encounter_status FROM encounters WHERE id = NEW.encounter_id;
    IF encounter_status <> 'IN_PROGRESS' THEN
        RAISE EXCEPTION 'encounter % is % and its diagnoses cannot change', NEW.encounter_id, encounter_status;
    END IF;
    IF TG_OP = 'UPDATE' AND (OLD.withdrawn_at IS NOT NULL OR NEW.withdrawn_at IS NULL
        OR NEW.diagnosis_code <> OLD.diagnosis_code OR NEW.diagnosis_name <> OLD.diagnosis_name
        OR NEW.rank <> OLD.rank OR NEW.coding_system <> OLD.coding_system
        OR NEW.encounter_id <> OLD.encounter_id) THEN
        RAISE EXCEPTION 'a diagnosis can only be withdrawn';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER diagnoses_guarded
    BEFORE INSERT OR UPDATE OR DELETE ON diagnoses
    FOR EACH ROW EXECUTE FUNCTION diagnoses_guard();

-- Vital signs, from triage or from the consultation, are never changed either.
CREATE FUNCTION vital_signs_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'vital signs are append only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER vital_signs_no_change
    BEFORE UPDATE OR DELETE ON vital_signs
    FOR EACH ROW EXECUTE FUNCTION vital_signs_append_only();
