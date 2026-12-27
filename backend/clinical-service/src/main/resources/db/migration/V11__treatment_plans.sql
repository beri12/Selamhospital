-- Treatment plans: what is being treated, the goals, the steps towards them,
-- and when the plan is reviewed next (docs/treatment-plans.md). A plan spans
-- visits, so it stands beside consultations and does not belong to one.

CREATE TABLE treatment_plans (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL,
    facility_id      UUID          NOT NULL,
    patient_id       UUID          NOT NULL,
    encounter_id     UUID REFERENCES encounters (id),
    problem          VARCHAR(200)  NOT NULL,
    status           VARCHAR(12)   NOT NULL DEFAULT 'ACTIVE',
    lead_id          UUID          NOT NULL,
    lead_name        VARCHAR(160),
    review_on        DATE          NOT NULL,
    started_by       UUID          NOT NULL,
    started_by_name  VARCHAR(160),
    started_at       TIMESTAMPTZ   NOT NULL,
    closed_by        UUID,
    closed_by_name   VARCHAR(160),
    closed_at        TIMESTAMPTZ,
    outcome          VARCHAR(2000),
    CONSTRAINT chk_plan_status CHECK (status IN ('ACTIVE', 'COMPLETED', 'STOPPED')),
    CONSTRAINT chk_plan_closed CHECK ((status = 'ACTIVE') = (closed_at IS NULL)
        AND (closed_at IS NULL) = (closed_by IS NULL) AND (closed_at IS NULL) = (outcome IS NULL))
);
CREATE INDEX idx_plan_patient ON treatment_plans (organization_id, facility_id, patient_id, started_at DESC);
CREATE INDEX idx_plan_lead ON treatment_plans (organization_id, facility_id, lead_id, review_on) WHERE status = 'ACTIVE';
-- One active plan for a problem, however many times the button is pressed.
CREATE UNIQUE INDEX uq_plan_problem ON treatment_plans (organization_id, facility_id, patient_id, lower(problem))
    WHERE status = 'ACTIVE';

CREATE TABLE plan_goals (
    id              UUID PRIMARY KEY,
    plan_id         UUID         NOT NULL REFERENCES treatment_plans (id),
    position        INTEGER      NOT NULL,
    description     VARCHAR(300) NOT NULL,
    target_on       DATE,
    status          VARCHAR(10)  NOT NULL DEFAULT 'OPEN',
    settled_by_name VARCHAR(160),
    settled_at      TIMESTAMPTZ,
    CONSTRAINT uq_goal_position UNIQUE (plan_id, position),
    CONSTRAINT chk_goal_status CHECK (status IN ('OPEN', 'MET', 'NOT_MET', 'DROPPED')),
    CONSTRAINT chk_goal_settled CHECK ((status = 'OPEN') = (settled_at IS NULL))
);

CREATE TABLE plan_steps (
    id              UUID PRIMARY KEY,
    plan_id         UUID         NOT NULL REFERENCES treatment_plans (id),
    position        INTEGER      NOT NULL,
    kind            VARCHAR(12)  NOT NULL,
    description     VARCHAR(300) NOT NULL,
    how_often       VARCHAR(120),
    by_whom         VARCHAR(12)  NOT NULL,
    status          VARCHAR(10)  NOT NULL DEFAULT 'ACTIVE',
    settled_by_name VARCHAR(160),
    settled_at      TIMESTAMPTZ,
    CONSTRAINT uq_step_position UNIQUE (plan_id, position),
    CONSTRAINT chk_step_kind CHECK (kind IN ('TREATMENT', 'MONITORING', 'THERAPY', 'EDUCATION', 'REFERRAL', 'OTHER')),
    CONSTRAINT chk_step_who CHECK (by_whom IN ('DOCTOR', 'NURSE', 'PATIENT', 'OTHER')),
    CONSTRAINT chk_step_status CHECK (status IN ('ACTIVE', 'DONE', 'STOPPED')),
    CONSTRAINT chk_step_settled CHECK ((status = 'ACTIVE') = (settled_at IS NULL))
);

-- Everything done to the plan and every progress note, in order.
CREATE TABLE plan_entries (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    plan_id    UUID         NOT NULL REFERENCES treatment_plans (id),
    action     VARCHAR(20)  NOT NULL,
    subject    VARCHAR(300),
    note       VARCHAR(2000),
    review_on  DATE,
    by_id      UUID         NOT NULL,
    by_name    VARCHAR(160),
    at         TIMESTAMPTZ  NOT NULL,
    CONSTRAINT chk_entry_action CHECK (action IN ('STARTED', 'PROGRESS', 'REVIEWED', 'GOAL_ADDED', 'GOAL_MET',
        'GOAL_NOT_MET', 'GOAL_DROPPED', 'STEP_ADDED', 'STEP_DONE', 'STEP_STOPPED', 'TAKEN_OVER', 'COMPLETED', 'STOPPED'))
);
CREATE INDEX idx_plan_entries ON plan_entries (plan_id, id DESC);

CREATE FUNCTION treatment_plan_guard() RETURNS trigger AS $$
DECLARE
    plan_status VARCHAR(12);
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Treatment plans are kept: nothing in them is deleted';
    END IF;
    IF TG_TABLE_NAME = 'treatment_plans' THEN
        IF OLD.status <> 'ACTIVE' THEN
            RAISE EXCEPTION 'A closed treatment plan cannot change';
        END IF;
        IF (to_jsonb(NEW) - ARRAY['status', 'lead_id', 'lead_name', 'review_on', 'closed_by', 'closed_by_name', 'closed_at', 'outcome'])
           IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'lead_id', 'lead_name', 'review_on', 'closed_by', 'closed_by_name', 'closed_at', 'outcome']) THEN
            RAISE EXCEPTION 'A treatment plan keeps its patient, problem and author';
        END IF;
        RETURN NEW;
    END IF;
    IF TG_TABLE_NAME = 'plan_entries' AND TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Treatment plan entries are kept as written';
    END IF;
    SELECT status INTO plan_status FROM treatment_plans WHERE id = NEW.plan_id;
    IF plan_status <> 'ACTIVE' THEN
        RAISE EXCEPTION 'A closed treatment plan cannot change';
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF OLD.settled_at IS NOT NULL THEN
            RAISE EXCEPTION 'This goal or step is already settled';
        END IF;
        IF (to_jsonb(NEW) - ARRAY['status', 'settled_by_name', 'settled_at'])
           IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'settled_by_name', 'settled_at']) THEN
            RAISE EXCEPTION 'Goals and steps are kept as written: settle this one and add another';
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER treatment_plans_guard BEFORE UPDATE OR DELETE ON treatment_plans
    FOR EACH ROW EXECUTE FUNCTION treatment_plan_guard();
CREATE TRIGGER plan_goals_guard BEFORE INSERT OR UPDATE OR DELETE ON plan_goals
    FOR EACH ROW EXECUTE FUNCTION treatment_plan_guard();
CREATE TRIGGER plan_steps_guard BEFORE INSERT OR UPDATE OR DELETE ON plan_steps
    FOR EACH ROW EXECUTE FUNCTION treatment_plan_guard();
CREATE TRIGGER plan_entries_guard BEFORE INSERT OR UPDATE OR DELETE ON plan_entries
    FOR EACH ROW EXECUTE FUNCTION treatment_plan_guard();
