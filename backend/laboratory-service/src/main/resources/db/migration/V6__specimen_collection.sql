-- Who the specimen was taken from, as checked at the bedside: who confirmed
-- the patient's name, and which second identifier matched the record. Null on
-- specimens collected before this was recorded.
ALTER TABLE lab_samples ADD COLUMN identity_confirmed_by VARCHAR(20);
ALTER TABLE lab_samples ADD COLUMN identity_confirmed_by_name VARCHAR(160);
ALTER TABLE lab_samples ADD COLUMN identity_checks VARCHAR(40);
ALTER TABLE lab_samples ADD CONSTRAINT chk_sample_identity CHECK (
    identity_confirmed_by IS NULL
    OR (identity_confirmed_by IN ('PATIENT', 'RELATIVE', 'STAFF')
        AND identity_checks IN ('CARD', 'DATE_OF_BIRTH', 'CARD,DATE_OF_BIRTH')
        AND (identity_confirmed_by = 'PATIENT' OR identity_confirmed_by_name IS NOT NULL)));

-- What the laboratory found when it received the specimen.
ALTER TABLE lab_samples ADD COLUMN condition VARCHAR(20);
ALTER TABLE lab_samples ADD COLUMN condition_note VARCHAR(255);
ALTER TABLE lab_samples ADD CONSTRAINT chk_sample_condition CHECK (condition IS NULL OR condition IN
    ('GOOD', 'HAEMOLYSED', 'CLOTTED', 'LIPAEMIC', 'ICTERIC', 'LOW_VOLUME', 'LEAKING', 'OTHER'));

CREATE INDEX idx_samples_collected ON lab_samples (facility_id, collected_at) WHERE status = 'COLLECTED';

-- Why a specimen could not be taken. The order stays waiting.
CREATE TABLE lab_collection_problems (
    id               UUID PRIMARY KEY,
    lab_order_id     UUID         NOT NULL REFERENCES lab_orders (id),
    organization_id  UUID         NOT NULL,
    facility_id      UUID         NOT NULL,
    reason           VARCHAR(20)  NOT NULL CHECK (reason IN
        ('ABSENT', 'DECLINED', 'NOT_PREPARED', 'DIFFICULT', 'NO_SUPPLIES', 'OTHER')),
    note             VARCHAR(255),
    recorded_by      UUID         NOT NULL,
    recorded_by_name VARCHAR(160),
    recorded_at      TIMESTAMPTZ  NOT NULL,
    CHECK (reason <> 'OTHER' OR note IS NOT NULL)
);
CREATE INDEX idx_collection_problems_order ON lab_collection_problems (lab_order_id, recorded_at);

-- Every label sent to a printer. A second label for one tube needs a reason.
CREATE TABLE lab_label_prints (
    id              UUID PRIMARY KEY,
    sample_id       UUID        NOT NULL REFERENCES lab_samples (id),
    organization_id UUID        NOT NULL,
    print_number    INTEGER     NOT NULL,
    reason          VARCHAR(255),
    printed_by      UUID        NOT NULL,
    printed_by_name VARCHAR(160),
    printed_at      TIMESTAMPTZ NOT NULL,
    UNIQUE (sample_id, print_number),
    CHECK (print_number = 1 OR reason IS NOT NULL)
);

CREATE TRIGGER lab_collection_problems_append_only BEFORE UPDATE OR DELETE ON lab_collection_problems
    FOR EACH ROW EXECUTE FUNCTION lab_append_only();
CREATE TRIGGER lab_label_prints_append_only BEFORE UPDATE OR DELETE ON lab_label_prints
    FOR EACH ROW EXECUTE FUNCTION lab_append_only();

-- What was recorded at collection stays as it was recorded.
CREATE FUNCTION lab_samples_guard() RETURNS trigger AS $$
BEGIN
    IF (NEW.lab_order_id, NEW.barcode, NEW.sample_type, NEW.collected_at, NEW.collected_by, NEW.collected_by_name,
        NEW.identity_confirmed_by, NEW.identity_confirmed_by_name, NEW.identity_checks)
       IS DISTINCT FROM
       (OLD.lab_order_id, OLD.barcode, OLD.sample_type, OLD.collected_at, OLD.collected_by, OLD.collected_by_name,
        OLD.identity_confirmed_by, OLD.identity_confirmed_by_name, OLD.identity_checks) THEN
        RAISE EXCEPTION 'how a specimen was collected is never rewritten';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER lab_samples_guarded BEFORE UPDATE ON lab_samples
    FOR EACH ROW EXECUTE FUNCTION lab_samples_guard();
