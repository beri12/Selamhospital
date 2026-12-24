-- Admission, transfer and discharge. V1's tables are extended, not replaced.
-- nursing_assignments stays unused for now.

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

-- Wards and beds.
ALTER TABLE wards ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE wards ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT NOW();
ALTER TABLE wards ADD COLUMN created_by UUID;
ALTER TABLE wards ADD CONSTRAINT uq_ward_name UNIQUE (facility_id, name);
CREATE INDEX idx_wards_facility ON wards (organization_id, facility_id);

ALTER TABLE beds ADD COLUMN organization_id UUID;
UPDATE beds b SET organization_id = w.organization_id FROM wards w WHERE w.id = b.ward_id;
ALTER TABLE beds ALTER COLUMN organization_id SET NOT NULL;
ALTER TABLE beds ADD COLUMN status_note VARCHAR(300);
ALTER TABLE beds ADD COLUMN status_changed_at TIMESTAMPTZ NOT NULL DEFAULT NOW();
ALTER TABLE beds ADD COLUMN status_changed_by UUID;

-- Requests from doctors.
ALTER TABLE admission_requests ADD COLUMN requested_by_name VARCHAR(160);
ALTER TABLE admission_requests ADD COLUMN closed_at TIMESTAMPTZ;
ALTER TABLE admission_requests ADD COLUMN closed_by UUID;
ALTER TABLE admission_requests ADD COLUMN cancel_reason VARCHAR(500);
ALTER TABLE admission_requests ADD CONSTRAINT chk_request_urgency CHECK (urgency IN ('ROUTINE', 'URGENT', 'EMERGENCY'));
ALTER TABLE admission_requests ADD CONSTRAINT chk_request_ward_type CHECK (ward_type IN
    ('MEDICAL', 'SURGICAL', 'MATERNITY', 'PAEDIATRIC', 'ICU', 'ISOLATION', 'RECOVERY'));
ALTER TABLE admission_requests ADD CONSTRAINT chk_request_reason CHECK (length(btrim(reason)) >= 5);
ALTER TABLE admission_requests ADD CONSTRAINT chk_request_cancelled CHECK (
    status <> 'CANCELLED' OR (cancel_reason IS NOT NULL AND closed_at IS NOT NULL));
-- One waiting request per patient.
CREATE UNIQUE INDEX uq_request_waiting ON admission_requests (organization_id, patient_id) WHERE status = 'WAITING';
CREATE INDEX idx_requests_facility ON admission_requests (organization_id, facility_id, status, requested_at);

-- Admissions, and the three things discharge needs: a signed summary, the
-- bill cleared, and the discharge itself.
ALTER TABLE admissions ADD COLUMN encounter_id UUID;
ALTER TABLE admissions ADD COLUMN attending_doctor_name VARCHAR(160);
ALTER TABLE admissions ADD COLUMN admitted_by UUID;
ALTER TABLE admissions ADD COLUMN admitted_by_name VARCHAR(160);
ALTER TABLE admissions ADD COLUMN reason VARCHAR(2000);
ALTER TABLE admissions ADD COLUMN discharge_summary TEXT;
ALTER TABLE admissions ADD COLUMN summary_signed_by UUID;
ALTER TABLE admissions ADD COLUMN summary_signed_by_name VARCHAR(160);
ALTER TABLE admissions ADD COLUMN summary_signed_at TIMESTAMPTZ;
ALTER TABLE admissions ADD COLUMN clearance_basis VARCHAR(20);
ALTER TABLE admissions ADD COLUMN clearance_reference VARCHAR(300);
ALTER TABLE admissions ADD COLUMN cleared_by UUID;
ALTER TABLE admissions ADD COLUMN cleared_by_name VARCHAR(160);
ALTER TABLE admissions ADD COLUMN cleared_at TIMESTAMPTZ;
ALTER TABLE admissions ADD COLUMN discharged_by UUID;
ALTER TABLE admissions ADD COLUMN discharged_by_name VARCHAR(160);
ALTER TABLE admissions ADD COLUMN discharge_destination VARCHAR(40);
ALTER TABLE admissions ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE admissions ALTER COLUMN admission_date DROP DEFAULT;
ALTER TABLE admissions ADD CONSTRAINT chk_admission_type CHECK (admission_type IN ('ELECTIVE', 'EMERGENCY', 'TRANSFER_IN'));
ALTER TABLE admissions ADD CONSTRAINT chk_summary_signed CHECK (
    discharge_summary_signed = (summary_signed_at IS NOT NULL)
    AND (summary_signed_at IS NULL OR (summary_signed_by IS NOT NULL AND discharge_summary IS NOT NULL)));
ALTER TABLE admissions ADD CONSTRAINT chk_clearance CHECK (
    final_invoice_settled = (cleared_at IS NOT NULL)
    AND (cleared_at IS NULL OR (cleared_by IS NOT NULL AND clearance_basis IN ('PAID', 'DEFERRED')
                                AND clearance_reference IS NOT NULL)));
ALTER TABLE admissions ADD CONSTRAINT chk_discharge_destination CHECK (discharge_destination IS NULL
    OR discharge_destination IN ('HOME', 'REFERRED', 'AGAINST_ADVICE', 'DECEASED'));
-- A patient is admitted once at a time, anywhere in the organisation.
CREATE UNIQUE INDEX uq_patient_live_admission ON admissions (organization_id, patient_id)
    WHERE status IN ('ADMITTED', 'DISCHARGE_PLANNED');

ALTER TABLE bed_assignments ADD COLUMN assigned_by_name VARCHAR(160);
ALTER TABLE bed_assignments ADD COLUMN released_by UUID;
ALTER TABLE bed_assignments ADD CONSTRAINT chk_released_after CHECK (released_at IS NULL OR released_at >= assigned_at);
ALTER TABLE bed_transfers ADD COLUMN transferred_by_name VARCHAR(160);
ALTER TABLE bed_transfers ADD CONSTRAINT chk_transfer_reason CHECK (length(btrim(reason)) >= 5);
ALTER TABLE bed_transfers ADD CONSTRAINT chk_transfer_other_bed CHECK (from_bed_id <> to_bed_id);

-- What happened stays as it happened.
CREATE FUNCTION adt_guard() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION '% rows are kept as written', TG_TABLE_NAME;
    END IF;
    IF TG_TABLE_NAME = 'bed_transfers' THEN
        RAISE EXCEPTION 'A transfer is kept as written';
    END IF;
    IF TG_TABLE_NAME = 'bed_assignments' THEN
        IF OLD.released_at IS NOT NULL OR NEW.bed_id <> OLD.bed_id OR NEW.admission_id <> OLD.admission_id
           OR NEW.assigned_at <> OLD.assigned_at THEN
            RAISE EXCEPTION 'A bed assignment is kept as written; it can be released once';
        END IF;
    END IF;
    IF TG_TABLE_NAME = 'admissions' THEN
        IF OLD.status = 'DISCHARGED' THEN
            RAISE EXCEPTION 'A discharged admission is kept as written';
        END IF;
        IF OLD.summary_signed_at IS NOT NULL AND (NEW.discharge_summary IS DISTINCT FROM OLD.discharge_summary
            OR NEW.summary_signed_at IS DISTINCT FROM OLD.summary_signed_at) THEN
            RAISE EXCEPTION 'A signed discharge summary is kept as written';
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER bed_transfers_kept BEFORE UPDATE OR DELETE ON bed_transfers
    FOR EACH ROW EXECUTE FUNCTION adt_guard();
CREATE TRIGGER bed_assignments_kept BEFORE UPDATE OR DELETE ON bed_assignments
    FOR EACH ROW EXECUTE FUNCTION adt_guard();
CREATE TRIGGER admissions_kept BEFORE UPDATE OR DELETE ON admissions
    FOR EACH ROW EXECUTE FUNCTION adt_guard();
