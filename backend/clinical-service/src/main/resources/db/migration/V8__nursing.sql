-- Nursing on the ward: observations with their early warning score, and the
-- medication administration record (docs/nursing.md). Both are kept as
-- written; a wrong entry is marked entered in error, with a reason, once.

-- When the stay began, so the record lists only medicines ordered for it.
ALTER TABLE patient_stays ADD COLUMN started_at TIMESTAMPTZ;
UPDATE patient_stays SET started_at = updated_at WHERE started_at IS NULL;
ALTER TABLE patient_stays ALTER COLUMN started_at SET NOT NULL;

CREATE TABLE nursing_observations (
    id                   UUID PRIMARY KEY,
    organization_id      UUID          NOT NULL,
    facility_id          UUID          NOT NULL,
    patient_id           UUID          NOT NULL,
    admission_id         UUID          NOT NULL,
    observed_at          TIMESTAMPTZ   NOT NULL,
    respiratory_rate     INTEGER,
    oxygen_saturation    INTEGER,
    on_oxygen            BOOLEAN,
    systolic_bp          INTEGER,
    diastolic_bp         INTEGER,
    heart_rate           INTEGER,
    consciousness        VARCHAR(12),
    temperature          NUMERIC(4, 1),
    pain_score           INTEGER,
    note                 VARCHAR(1000),
    score                INTEGER,
    risk                 VARCHAR(20)   NOT NULL,
    recorded_by          UUID          NOT NULL,
    recorded_by_name     VARCHAR(160),
    recorded_at          TIMESTAMPTZ   NOT NULL,
    error_reason         VARCHAR(500),
    error_marked_by      UUID,
    error_marked_by_name VARCHAR(160),
    error_marked_at      TIMESTAMPTZ,
    CONSTRAINT chk_obs_risk CHECK (risk IN ('LOW', 'LOW_MEDIUM', 'MEDIUM', 'HIGH', 'INCOMPLETE')),
    CONSTRAINT chk_obs_score CHECK ((score IS NULL) = (risk = 'INCOMPLETE')),
    CONSTRAINT chk_obs_consciousness CHECK (consciousness IS NULL
        OR consciousness IN ('ALERT', 'CONFUSION', 'VOICE', 'PAIN', 'UNRESPONSIVE')),
    CONSTRAINT chk_obs_something CHECK (num_nonnulls(respiratory_rate, oxygen_saturation, systolic_bp, heart_rate,
        consciousness, temperature, pain_score) > 0),
    CONSTRAINT chk_obs_error CHECK ((error_marked_at IS NULL) = (error_reason IS NULL)
        AND (error_marked_at IS NULL) = (error_marked_by IS NULL))
);

CREATE INDEX idx_obs_patient ON nursing_observations (organization_id, facility_id, patient_id, observed_at DESC);

CREATE TABLE medication_administrations (
    id                    UUID PRIMARY KEY,
    organization_id       UUID          NOT NULL,
    facility_id           UUID          NOT NULL,
    patient_id            UUID          NOT NULL,
    admission_id          UUID          NOT NULL,
    order_id              UUID          NOT NULL REFERENCES clinical_orders (id),
    idempotency_key       VARCHAR(80)   NOT NULL,
    outcome               VARCHAR(20)   NOT NULL,
    status                VARCHAR(20)   NOT NULL,
    dose_given            VARCHAR(120),
    route                 VARCHAR(40),
    administered_at       TIMESTAMPTZ   NOT NULL,
    not_given_reason      VARCHAR(30),
    note                  VARCHAR(1000),
    allergy_override      VARCHAR(500),
    repeat_reason         VARCHAR(500),
    controlled            BOOLEAN       NOT NULL,
    recorded_by           UUID          NOT NULL,
    recorded_by_name      VARCHAR(160),
    recorded_at           TIMESTAMPTZ   NOT NULL,
    witnessed_by          UUID,
    witnessed_by_name     VARCHAR(160),
    witnessed_at          TIMESTAMPTZ,
    error_reason          VARCHAR(500),
    error_marked_by       UUID,
    error_marked_by_name  VARCHAR(160),
    error_marked_at       TIMESTAMPTZ,
    CONSTRAINT uq_administration_key UNIQUE (organization_id, idempotency_key),
    CONSTRAINT chk_mar_outcome CHECK (outcome IN ('GIVEN', 'NOT_GIVEN')),
    CONSTRAINT chk_mar_status CHECK (status IN ('RECORDED', 'AWAITING_WITNESS', 'WITNESSED')),
    CONSTRAINT chk_mar_given CHECK (outcome <> 'GIVEN' OR (dose_given IS NOT NULL AND not_given_reason IS NULL)),
    CONSTRAINT chk_mar_not_given CHECK (outcome <> 'NOT_GIVEN' OR (not_given_reason IN
        ('REFUSED', 'NIL_BY_MOUTH', 'UNAVAILABLE', 'HELD', 'PATIENT_AWAY', 'OTHER') AND dose_given IS NULL)),
    CONSTRAINT chk_mar_witness CHECK ((status = 'WITNESSED') = (witnessed_at IS NOT NULL)
        AND (witnessed_at IS NULL) = (witnessed_by IS NULL)
        AND (witnessed_by IS NULL OR witnessed_by <> recorded_by)),
    CONSTRAINT chk_mar_controlled CHECK (status <> 'RECORDED' OR NOT controlled OR outcome = 'NOT_GIVEN'),
    CONSTRAINT chk_mar_allergy_reason CHECK (allergy_override IS NULL OR length(btrim(allergy_override)) >= 10),
    CONSTRAINT chk_mar_error CHECK ((error_marked_at IS NULL) = (error_reason IS NULL)
        AND (error_marked_at IS NULL) = (error_marked_by IS NULL))
);

CREATE INDEX idx_mar_order ON medication_administrations (order_id, administered_at DESC);
CREATE INDEX idx_mar_patient ON medication_administrations (organization_id, facility_id, patient_id, administered_at DESC);

-- Kept as written. The only changes: a witness, once, on a controlled dose;
-- and marking the entry in error, once, with its reason.
CREATE FUNCTION nursing_guard() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Nursing records are kept as written';
    END IF;
    IF OLD.error_marked_at IS NOT NULL THEN
        RAISE EXCEPTION 'Nursing records are kept as written: this entry is already marked in error';
    END IF;
    IF TG_TABLE_NAME = 'nursing_observations' THEN
        IF (to_jsonb(NEW) - ARRAY['error_reason', 'error_marked_by', 'error_marked_by_name', 'error_marked_at'])
           IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['error_reason', 'error_marked_by', 'error_marked_by_name', 'error_marked_at']) THEN
            RAISE EXCEPTION 'Nursing records are kept as written';
        END IF;
    ELSE
        IF (to_jsonb(NEW) - ARRAY['error_reason', 'error_marked_by', 'error_marked_by_name', 'error_marked_at',
                                  'status', 'witnessed_by', 'witnessed_by_name', 'witnessed_at'])
           IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['error_reason', 'error_marked_by', 'error_marked_by_name',
                                  'error_marked_at', 'status', 'witnessed_by', 'witnessed_by_name', 'witnessed_at']) THEN
            RAISE EXCEPTION 'Nursing records are kept as written';
        END IF;
        IF OLD.witnessed_at IS NOT NULL AND NEW.witnessed_at IS DISTINCT FROM OLD.witnessed_at THEN
            RAISE EXCEPTION 'Nursing records are kept as written: the dose is already witnessed';
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER nursing_observations_guard BEFORE UPDATE OR DELETE ON nursing_observations
    FOR EACH ROW EXECUTE FUNCTION nursing_guard();
CREATE TRIGGER medication_administrations_guard BEFORE UPDATE OR DELETE ON medication_administrations
    FOR EACH ROW EXECUTE FUNCTION nursing_guard();
