-- Care relationship and break-glass (docs/security.md, Authorisation, check 3).

-- Who is attending which facility now, from the queue's ticket events. A
-- patient with a live ticket, or one closed in the last hours, is under the
-- facility's outpatient care team.
CREATE TABLE patient_attendance (
    ticket_id        UUID PRIMARY KEY,
    organization_id  UUID        NOT NULL,
    facility_id      UUID        NOT NULL,
    patient_id       UUID        NOT NULL,
    status           VARCHAR(20) NOT NULL,
    updated_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_attendance_status CHECK (status IN ('WAITING', 'CALLED', 'IN_ROOM', 'SERVED', 'ABANDONED'))
);

CREATE INDEX idx_attendance_patient ON patient_attendance (organization_id, facility_id, patient_id, updated_at DESC);

-- Emergency access to a patient's record by someone outside the care team.
-- Kept as written: never deleted; the only change is the one review.
CREATE TABLE break_glass_grants (
    id                UUID PRIMARY KEY,
    organization_id   UUID          NOT NULL,
    facility_id       UUID          NOT NULL,
    patient_id        UUID          NOT NULL,
    user_id           UUID          NOT NULL,
    user_name         VARCHAR(160),
    reason            VARCHAR(1000) NOT NULL,
    opened_at         TIMESTAMPTZ   NOT NULL,
    expires_at        TIMESTAMPTZ   NOT NULL,
    reviewed_by       UUID,
    reviewed_by_name  VARCHAR(160),
    reviewed_at       TIMESTAMPTZ,
    review_outcome    VARCHAR(20),
    review_note       VARCHAR(1000),
    CONSTRAINT chk_bg_reason CHECK (length(btrim(reason)) >= 20),
    CONSTRAINT chk_bg_window CHECK (expires_at > opened_at),
    CONSTRAINT chk_bg_outcome CHECK (review_outcome IS NULL OR review_outcome IN ('APPROPRIATE', 'INAPPROPRIATE')),
    CONSTRAINT chk_bg_reviewed CHECK ((reviewed_at IS NULL) = (review_outcome IS NULL)
                                      AND (reviewed_at IS NULL) = (reviewed_by IS NULL)),
    CONSTRAINT chk_bg_not_own CHECK (reviewed_by IS NULL OR reviewed_by <> user_id)
);

CREATE INDEX idx_bg_active ON break_glass_grants (organization_id, facility_id, patient_id, user_id, expires_at DESC);
CREATE INDEX idx_bg_unreviewed ON break_glass_grants (organization_id, opened_at) WHERE reviewed_at IS NULL;

CREATE FUNCTION break_glass_guard() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'A break-glass record is kept as written';
    END IF;
    IF OLD.reviewed_at IS NOT NULL
       OR NEW.id <> OLD.id OR NEW.organization_id <> OLD.organization_id OR NEW.facility_id <> OLD.facility_id
       OR NEW.patient_id <> OLD.patient_id OR NEW.user_id <> OLD.user_id
       OR NEW.user_name IS DISTINCT FROM OLD.user_name OR NEW.reason <> OLD.reason
       OR NEW.opened_at <> OLD.opened_at OR NEW.expires_at <> OLD.expires_at THEN
        RAISE EXCEPTION 'A break-glass record is kept as written; it can be reviewed once';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER break_glass_kept
    BEFORE UPDATE OR DELETE ON break_glass_grants
    FOR EACH ROW EXECUTE FUNCTION break_glass_guard();
