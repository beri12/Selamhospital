-- The pharmacy workflow: the formulary, stock received by batch, prescriptions
-- that arrive from consultations, verification, and dispensing first expiring
-- first out. V1's tables are extended, not replaced. Each facility has one
-- dispensing point for now: a stock row's warehouse_id is its facility_id.
-- Prices are not kept here: what a patient is charged comes from the
-- organisation's approved tariffs, through billing.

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

-- Formulary. A medicine has a code that prescriptions refer to.
ALTER TABLE medicines ADD COLUMN code VARCHAR(60);
ALTER TABLE medicines ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE medicines ADD COLUMN updated_at TIMESTAMPTZ;
ALTER TABLE medicines ADD COLUMN updated_by UUID;
ALTER TABLE medicines ALTER COLUMN unit_of_issue DROP DEFAULT;
ALTER TABLE medicines ALTER COLUMN status DROP DEFAULT;
ALTER TABLE medicines ADD CONSTRAINT uq_medicine_code UNIQUE (organization_id, code);
ALTER TABLE medicines ADD CONSTRAINT chk_medicine_status CHECK (status IN ('ACTIVE', 'INACTIVE'));

-- Batches. A recall is recorded, with who and why, and is not undone.
ALTER TABLE medicine_batches ALTER COLUMN selling_price DROP NOT NULL;
ALTER TABLE medicine_batches ALTER COLUMN status DROP DEFAULT;
ALTER TABLE medicine_batches ADD COLUMN recalled_at TIMESTAMPTZ;
ALTER TABLE medicine_batches ADD COLUMN recalled_by UUID;
ALTER TABLE medicine_batches ADD COLUMN recall_reason VARCHAR(255);
ALTER TABLE medicine_batches ADD CONSTRAINT chk_batch_recall CHECK (
    status <> 'RECALLED' OR (recalled_at IS NOT NULL AND recall_reason IS NOT NULL));

-- Prescriptions: one per consultation, one item per medication order.
ALTER TABLE prescriptions ADD COLUMN prescriber_name VARCHAR(160);
ALTER TABLE prescriptions ALTER COLUMN status DROP DEFAULT;
ALTER TABLE prescriptions ALTER COLUMN prescribed_at DROP DEFAULT;
CREATE UNIQUE INDEX uq_prescription_encounter ON prescriptions (encounter_id);
CREATE INDEX idx_prescriptions_patient ON prescriptions (organization_id, facility_id, patient_id, prescribed_at DESC);

ALTER TABLE prescription_items ALTER COLUMN medicine_id DROP NOT NULL;
ALTER TABLE prescription_items ALTER COLUMN status DROP DEFAULT;
ALTER TABLE prescription_items ADD COLUMN clinical_order_id UUID;
ALTER TABLE prescription_items ADD COLUMN medicine_code VARCHAR(60) NOT NULL DEFAULT '';
ALTER TABLE prescription_items ALTER COLUMN medicine_code DROP DEFAULT;
ALTER TABLE prescription_items ADD COLUMN medicine_name VARCHAR(255) NOT NULL DEFAULT '';
ALTER TABLE prescription_items ALTER COLUMN medicine_name DROP DEFAULT;
ALTER TABLE prescription_items ADD COLUMN route VARCHAR(40);
ALTER TABLE prescription_items ADD COLUMN unit_of_issue VARCHAR(40);
ALTER TABLE prescription_items ADD COLUMN controlled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE prescription_items ADD COLUMN priority VARCHAR(20) NOT NULL DEFAULT 'ROUTINE';
ALTER TABLE prescription_items ADD COLUMN safety_override_reason VARCHAR(500);
ALTER TABLE prescription_items ADD COLUMN prescribed_at TIMESTAMPTZ;
ALTER TABLE prescription_items ADD COLUMN verified_by UUID;
ALTER TABLE prescription_items ADD COLUMN verified_by_name VARCHAR(160);
ALTER TABLE prescription_items ADD COLUMN verified_at TIMESTAMPTZ;
ALTER TABLE prescription_items ADD COLUMN rejected_reason VARCHAR(500);
ALTER TABLE prescription_items ADD COLUMN dispensed_quantity NUMERIC(14, 3) NOT NULL DEFAULT 0;
ALTER TABLE prescription_items ADD COLUMN position INTEGER NOT NULL DEFAULT 0;
CREATE UNIQUE INDEX uq_item_clinical_order ON prescription_items (clinical_order_id) WHERE clinical_order_id IS NOT NULL;
CREATE INDEX idx_items_prescription ON prescription_items (prescription_id, position);
ALTER TABLE prescription_items ADD CONSTRAINT chk_item_status CHECK (status IN
    ('PENDING', 'VERIFIED', 'REJECTED', 'PARTIALLY_DISPENSED', 'DISPENSED'));
ALTER TABLE prescription_items ADD CONSTRAINT chk_item_quantity CHECK (
    quantity > 0 AND dispensed_quantity >= 0 AND dispensed_quantity <= quantity);
ALTER TABLE prescription_items ADD CONSTRAINT chk_item_rejected CHECK (
    status <> 'REJECTED' OR rejected_reason IS NOT NULL);
ALTER TABLE prescription_items ADD CONSTRAINT chk_item_verified CHECK (
    status IN ('PENDING', 'REJECTED') OR verified_by IS NOT NULL);

-- Dispensing. A controlled medicine is dispensed by someone other than the
-- pharmacist who verified it (V1's chk_controlled_second_check).
ALTER TABLE dispensing_records ADD COLUMN dispensed_by_name VARCHAR(160);
ALTER TABLE dispensing_records ADD COLUMN checked_by_name VARCHAR(160);
ALTER TABLE dispensing_records ALTER COLUMN dispensed_at DROP DEFAULT;
ALTER TABLE dispensing_items ALTER COLUMN unit_price DROP NOT NULL;
ALTER TABLE dispensing_items ALTER COLUMN line_total DROP NOT NULL;
CREATE INDEX idx_dispensing_prescription ON dispensing_records (prescription_id);
CREATE INDEX idx_dispensing_items_record ON dispensing_items (dispensing_record_id);

-- Stock movements and the controlled register are the ledger: added to, never changed.
ALTER TABLE stock_movements ADD COLUMN reason VARCHAR(255);
ALTER TABLE stock_movements ADD COLUMN performed_by_name VARCHAR(160);
ALTER TABLE stock_movements ALTER COLUMN created_at DROP DEFAULT;
ALTER TABLE stock_movements ADD CONSTRAINT chk_movement_reason CHECK (
    movement_type NOT IN ('ADJUSTMENT', 'DISPOSAL') OR reason IS NOT NULL);
ALTER TABLE controlled_register ALTER COLUMN witnessed_by DROP NOT NULL;
ALTER TABLE controlled_register ADD COLUMN movement_type VARCHAR(30);
ALTER TABLE controlled_register ADD COLUMN medicine_batch_id UUID;
ALTER TABLE controlled_register ALTER COLUMN recorded_at DROP DEFAULT;
ALTER TABLE controlled_register ADD CONSTRAINT chk_register_balance CHECK (
    balance_after = balance_before + change AND balance_after >= 0);
ALTER TABLE controlled_register ADD CONSTRAINT chk_register_witness CHECK (
    movement_type <> 'DISPENSE' OR (witnessed_by IS NOT NULL AND witnessed_by <> recorded_by));
CREATE INDEX idx_register_medicine ON controlled_register (facility_id, medicine_id, recorded_at);

CREATE FUNCTION pharmacy_ledger_guard() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% is a ledger: rows are added, never changed or removed', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER stock_movements_ledger BEFORE UPDATE OR DELETE ON stock_movements
    FOR EACH ROW EXECUTE FUNCTION pharmacy_ledger_guard();
CREATE TRIGGER controlled_register_ledger BEFORE UPDATE OR DELETE ON controlled_register
    FOR EACH ROW EXECUTE FUNCTION pharmacy_ledger_guard();
CREATE TRIGGER dispensing_records_ledger BEFORE UPDATE OR DELETE ON dispensing_records
    FOR EACH ROW EXECUTE FUNCTION pharmacy_ledger_guard();
CREATE TRIGGER dispensing_items_ledger BEFORE UPDATE OR DELETE ON dispensing_items
    FOR EACH ROW EXECUTE FUNCTION pharmacy_ledger_guard();

CREATE FUNCTION pharmacy_no_delete() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% rows are never deleted', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER prescriptions_no_delete BEFORE DELETE ON prescriptions
    FOR EACH ROW EXECUTE FUNCTION pharmacy_no_delete();
CREATE TRIGGER prescription_items_no_delete BEFORE DELETE ON prescription_items
    FOR EACH ROW EXECUTE FUNCTION pharmacy_no_delete();
CREATE TRIGGER medicine_batches_no_delete BEFORE DELETE ON medicine_batches
    FOR EACH ROW EXECUTE FUNCTION pharmacy_no_delete();
