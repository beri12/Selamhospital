-- The laboratory workflow: the test catalogue the laboratory keeps, orders
-- that arrive from consultations, specimens with barcodes, results entered,
-- verified and released, and the doctor's review. V1's tables are extended,
-- not replaced. lab_equipment and lab_quality_controls stay unused for now.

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

-- Catalogue: a test (what a doctor orders) and its analytes (what is measured).
ALTER TABLE lab_test_catalog ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE lab_test_catalog ADD COLUMN updated_at TIMESTAMPTZ;
ALTER TABLE lab_test_catalog ADD COLUMN updated_by UUID;
ALTER TABLE lab_test_catalog ALTER COLUMN turnaround_minutes DROP DEFAULT;

CREATE TABLE lab_analytes (
    id              UUID PRIMARY KEY,
    test_id         UUID         NOT NULL REFERENCES lab_test_catalog (id) ON DELETE CASCADE,
    organization_id UUID         NOT NULL,
    code            VARCHAR(60)  NOT NULL,
    name            VARCHAR(160) NOT NULL,
    result_type     VARCHAR(10)  NOT NULL,
    unit            VARCHAR(40),
    decimals        INTEGER,
    position        INTEGER      NOT NULL,
    CONSTRAINT uq_analyte_code UNIQUE (test_id, code),
    CONSTRAINT chk_analyte_type CHECK (result_type IN ('NUMERIC', 'TEXT')),
    CONSTRAINT chk_analyte_decimals CHECK (decimals IS NULL OR decimals BETWEEN 0 AND 4)
);

-- Reference and critical ranges, by sex and age, as the laboratory sets them.
-- None are shipped: each laboratory enters and signs off its own.
ALTER TABLE lab_reference_ranges ADD COLUMN analyte_id UUID REFERENCES lab_analytes (id) ON DELETE CASCADE;
ALTER TABLE lab_reference_ranges ADD COLUMN organization_id UUID;
ALTER TABLE lab_reference_ranges ALTER COLUMN unit DROP NOT NULL;
ALTER TABLE lab_reference_ranges ADD CONSTRAINT chk_range_sex CHECK (sex IS NULL OR sex IN ('FEMALE', 'MALE'));
ALTER TABLE lab_reference_ranges ADD CONSTRAINT chk_range_ages CHECK (
    age_low_years IS NULL OR age_high_years IS NULL OR age_low_years < age_high_years);
ALTER TABLE lab_reference_ranges ADD CONSTRAINT chk_range_order CHECK (
    (reference_low IS NULL OR reference_high IS NULL OR reference_low < reference_high)
    AND (panic_low IS NULL OR reference_low IS NULL OR panic_low < reference_low)
    AND (panic_high IS NULL OR reference_high IS NULL OR panic_high > reference_high));
CREATE INDEX idx_ranges_analyte ON lab_reference_ranges (analyte_id);

-- Orders, one per test, made from the clinical service's OrderPlaced events.
ALTER TABLE lab_orders ADD COLUMN test_id UUID REFERENCES lab_test_catalog (id);
ALTER TABLE lab_orders ADD COLUMN specimen_type VARCHAR(60);
ALTER TABLE lab_orders ADD COLUMN ordering_clinician_name VARCHAR(160);
ALTER TABLE lab_orders ADD COLUMN refused_reason VARCHAR(255);
ALTER TABLE lab_orders ADD COLUMN released_at TIMESTAMPTZ;
ALTER TABLE lab_orders ADD COLUMN reviewed_by UUID;
ALTER TABLE lab_orders ADD COLUMN reviewed_by_name VARCHAR(160);
ALTER TABLE lab_orders ADD COLUMN reviewed_at TIMESTAMPTZ;
ALTER TABLE lab_orders ALTER COLUMN ordered_at DROP DEFAULT;
ALTER TABLE lab_orders ALTER COLUMN status DROP DEFAULT;
ALTER TABLE lab_orders ADD CONSTRAINT chk_lab_order_status CHECK (status IN
    ('AWAITING_COLLECTION', 'COLLECTED', 'RECEIVED', 'RESULTED', 'RELEASED', 'REFUSED'));
ALTER TABLE lab_orders ADD CONSTRAINT chk_lab_order_priority CHECK (priority IN ('ROUTINE', 'URGENT', 'STAT'));
CREATE UNIQUE INDEX uq_lab_order_clinical ON lab_orders (clinical_order_id) WHERE clinical_order_id IS NOT NULL;
CREATE INDEX idx_lab_orders_patient ON lab_orders (organization_id, facility_id, patient_id, ordered_at DESC);
CREATE INDEX idx_lab_orders_encounter ON lab_orders (encounter_id);

-- Specimens. A barcode is issued when the specimen is collected.
ALTER TABLE lab_samples ADD COLUMN facility_id UUID;
ALTER TABLE lab_samples ADD COLUMN collected_by_name VARCHAR(160);
ALTER TABLE lab_samples ADD COLUMN received_by UUID;
ALTER TABLE lab_samples ADD COLUMN received_by_name VARCHAR(160);
ALTER TABLE lab_samples ADD COLUMN rejected_at TIMESTAMPTZ;
ALTER TABLE lab_samples ADD COLUMN rejected_by UUID;
ALTER TABLE lab_samples ALTER COLUMN status DROP DEFAULT;
-- Barcodes start with the facility code, which is unique only within an
-- organisation, so a barcode is unique per facility rather than everywhere.
ALTER TABLE lab_samples DROP CONSTRAINT lab_samples_barcode_key;
CREATE UNIQUE INDEX uq_sample_barcode ON lab_samples (facility_id, barcode);
CREATE INDEX idx_samples_order ON lab_samples (lab_order_id);

CREATE TABLE lab_barcode_counters (
    facility_id UUID    NOT NULL,
    day         DATE    NOT NULL,
    last_value  INTEGER NOT NULL,
    PRIMARY KEY (facility_id, day)
);

-- Results. Each entry for an order is a set of rows sharing an entry_id. A
-- later entry supersedes an earlier one; nothing is deleted or rewritten.
ALTER TABLE lab_results ADD COLUMN entry_id UUID;
ALTER TABLE lab_results ADD COLUMN entered_by_name VARCHAR(160);
ALTER TABLE lab_results ADD COLUMN verified_by_name VARCHAR(160);
ALTER TABLE lab_results ADD COLUMN panic_low NUMERIC(14, 4);
ALTER TABLE lab_results ADD COLUMN panic_high NUMERIC(14, 4);
ALTER TABLE lab_results ADD COLUMN range_label VARCHAR(80);
ALTER TABLE lab_results ADD COLUMN critical_called_by UUID;
ALTER TABLE lab_results ADD COLUMN superseded_at TIMESTAMPTZ;
ALTER TABLE lab_results ADD COLUMN position INTEGER NOT NULL DEFAULT 0;
-- Why a released result was changed. Required on every row of an amendment.
ALTER TABLE lab_results ADD COLUMN amendment_reason VARCHAR(500);
ALTER TABLE lab_results ALTER COLUMN status DROP DEFAULT;
ALTER TABLE lab_results ADD CONSTRAINT chk_result_status CHECK (status IN ('ENTERED', 'VERIFIED', 'SUPERSEDED'));
ALTER TABLE lab_results ADD CONSTRAINT chk_result_flag CHECK (abnormal_flag IS NULL OR abnormal_flag IN
    ('NORMAL', 'LOW', 'HIGH', 'PANIC_LOW', 'PANIC_HIGH'));
CREATE INDEX idx_results_entry ON lab_results (entry_id);

CREATE FUNCTION lab_results_guard() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'laboratory results are never deleted';
    END IF;
    IF NEW.numeric_value IS DISTINCT FROM OLD.numeric_value OR NEW.text_value IS DISTINCT FROM OLD.text_value
       OR NEW.analyte_code <> OLD.analyte_code OR NEW.unit IS DISTINCT FROM OLD.unit
       OR NEW.abnormal_flag IS DISTINCT FROM OLD.abnormal_flag OR NEW.entered_by IS DISTINCT FROM OLD.entered_by
       OR NEW.lab_order_id <> OLD.lab_order_id OR NEW.entry_id IS DISTINCT FROM OLD.entry_id
       OR NEW.amendment_reason IS DISTINCT FROM OLD.amendment_reason THEN
        RAISE EXCEPTION 'a laboratory result keeps its value; enter a new result instead';
    END IF;
    IF OLD.status = 'SUPERSEDED' THEN
        RAISE EXCEPTION 'a superseded result cannot change';
    END IF;
    IF OLD.status = 'VERIFIED' AND NEW.status <> 'SUPERSEDED' THEN
        RAISE EXCEPTION 'a verified result can only be superseded by a verified amendment';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER lab_results_guarded
    BEFORE UPDATE OR DELETE ON lab_results
    FOR EACH ROW EXECUTE FUNCTION lab_results_guard();

CREATE FUNCTION lab_no_delete() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% rows are never deleted', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER lab_orders_no_delete BEFORE DELETE ON lab_orders
    FOR EACH ROW EXECUTE FUNCTION lab_no_delete();
CREATE TRIGGER lab_samples_no_delete BEFORE DELETE ON lab_samples
    FOR EACH ROW EXECUTE FUNCTION lab_no_delete();
