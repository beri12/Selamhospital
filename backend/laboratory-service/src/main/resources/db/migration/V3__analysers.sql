-- Laboratory analysers. What an analyser sends is kept as it came, against the
-- specimen whose barcode it read. It is not a result: a technician accepts it
-- into one, and it is then flagged, verified and released like any other.
-- lab_quality_controls stays unused; control runs are kept here, unjudged.

-- V1's lab_equipment was never written to. sender is the name the analyser gives
-- itself (HL7 MSH-3, ASTM H-5); connection is the address it must call from, if set.
ALTER TABLE lab_equipment ADD COLUMN sender VARCHAR(80);
ALTER TABLE lab_equipment ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE lab_equipment ADD COLUMN updated_at TIMESTAMPTZ;
ALTER TABLE lab_equipment ADD COLUMN updated_by UUID;
ALTER TABLE lab_equipment ALTER COLUMN status DROP DEFAULT;
UPDATE lab_equipment SET status = 'INACTIVE';
ALTER TABLE lab_equipment ADD CONSTRAINT chk_equipment_status CHECK (status IN ('ACTIVE', 'INACTIVE'));
-- A connection says only who it is and where it calls from, so that pair must name one analyser.
CREATE UNIQUE INDEX uq_equipment_sender ON lab_equipment (protocol, sender, COALESCE(connection, ''))
    WHERE sender IS NOT NULL;

-- Which of the analyser's codes is which analyte of which test. unit is how the
-- analyser writes the unit, where that differs from the catalogue's.
CREATE TABLE lab_analyser_codes (
    id              UUID PRIMARY KEY,
    equipment_id    UUID        NOT NULL REFERENCES lab_equipment (id),
    organization_id UUID        NOT NULL,
    position        INTEGER     NOT NULL,
    code            VARCHAR(60) NOT NULL,
    test_id         UUID        NOT NULL REFERENCES lab_test_catalog (id),
    analyte_code    VARCHAR(60) NOT NULL,
    unit            VARCHAR(40),
    CONSTRAINT uq_analyser_code UNIQUE (equipment_id, test_id, code),
    CONSTRAINT uq_analyser_analyte UNIQUE (equipment_id, test_id, analyte_code)
);

-- One specimen of one message. The hash makes a message sent again, because its
-- acknowledgement was lost, land once.
CREATE TABLE lab_analyser_runs (
    id               UUID PRIMARY KEY,
    seq              BIGSERIAL    NOT NULL UNIQUE,
    equipment_id     UUID         NOT NULL REFERENCES lab_equipment (id),
    organization_id  UUID         NOT NULL,
    facility_id      UUID         NOT NULL,
    message_hash     CHAR(64)     NOT NULL,
    position         INTEGER      NOT NULL,
    control_id       VARCHAR(200),
    kind             VARCHAR(10)  NOT NULL,
    specimen_ids     VARCHAR(500),
    patient_ids      VARCHAR(500),
    sample_id        UUID         REFERENCES lab_samples (id),
    ambiguous        BOOLEAN      NOT NULL DEFAULT FALSE,
    received_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_run_message UNIQUE (equipment_id, message_hash, position),
    CONSTRAINT chk_run_kind CHECK (kind IN ('PATIENT', 'QC', 'TEST')),
    CONSTRAINT chk_run_sample CHECK (sample_id IS NULL OR kind = 'PATIENT')
);
CREATE INDEX idx_runs_sample ON lab_analyser_runs (sample_id) WHERE sample_id IS NOT NULL;
CREATE INDEX idx_runs_recent ON lab_analyser_runs (organization_id, facility_id, received_at DESC);

CREATE TABLE lab_analyser_readings (
    id            UUID PRIMARY KEY,
    run_id        UUID         NOT NULL REFERENCES lab_analyser_runs (id),
    position      INTEGER      NOT NULL,
    code          VARCHAR(200) NOT NULL,
    name          VARCHAR(200),
    value         VARCHAR(500),
    unit          VARCHAR(80),
    flags         VARCHAR(80),
    result_status VARCHAR(20),
    is_final      BOOLEAN      NOT NULL,
    analysed_at   TIMESTAMPTZ
);
CREATE INDEX idx_readings_run ON lab_analyser_readings (run_id);

CREATE FUNCTION lab_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% rows are never changed or deleted', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER lab_analyser_runs_fixed BEFORE UPDATE OR DELETE ON lab_analyser_runs
    FOR EACH ROW EXECUTE FUNCTION lab_append_only();
CREATE TRIGGER lab_analyser_readings_fixed BEFORE UPDATE OR DELETE ON lab_analyser_readings
    FOR EACH ROW EXECUTE FUNCTION lab_append_only();

-- Where a result's value came from, fixed with the value.
ALTER TABLE lab_results ADD COLUMN analyser_reading_id UUID REFERENCES lab_analyser_readings (id);
ALTER TABLE lab_results ADD COLUMN analyser_name VARCHAR(160);
ALTER TABLE lab_results ADD CONSTRAINT chk_result_source CHECK (
    (source = 'MANUAL' AND analyser_reading_id IS NULL) OR (source = 'ANALYSER' AND analyser_reading_id IS NOT NULL));

CREATE FUNCTION lab_results_source_guard() RETURNS trigger AS $$
BEGIN
    IF NEW.source <> OLD.source OR NEW.analyser_reading_id IS DISTINCT FROM OLD.analyser_reading_id
       OR NEW.analyser_name IS DISTINCT FROM OLD.analyser_name THEN
        RAISE EXCEPTION 'a laboratory result keeps its source';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER lab_results_source_guarded BEFORE UPDATE ON lab_results
    FOR EACH ROW EXECUTE FUNCTION lab_results_source_guard();
