-- Staff messages and tasks. Both are kept as written: a message is never
-- edited or deleted, and a task keeps who did what to it.

-- From selam.facility: which branches are open, and their local time.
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

-- From selam.staff: who works where, with which roles. Names only.
CREATE TABLE staff_reference (
    user_id         UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    full_name       VARCHAR(200) NOT NULL,
    roles           TEXT[]       NOT NULL,
    facility_ids    UUID[]       NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    source_occurred_at TIMESTAMPTZ NOT NULL,
    received_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_staff_reference_facilities ON staff_reference USING GIN (facility_ids);

-- direct_key is the two people's ids in order, so two people share one
-- conversation however often either starts it. A group has a subject instead.
CREATE TABLE conversations (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    subject         VARCHAR(120),
    direct_key      VARCHAR(80) UNIQUE,
    last_seq        BIGINT       NOT NULL DEFAULT 0,
    last_message_at TIMESTAMPTZ  NOT NULL,
    created_by      UUID         NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT chk_conversation_kind CHECK ((direct_key IS NULL) <> (subject IS NULL))
);

CREATE TABLE conversation_participants (
    conversation_id UUID   NOT NULL REFERENCES conversations (id),
    user_id         UUID   NOT NULL,
    last_read_seq   BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (conversation_id, user_id)
);
CREATE INDEX idx_participants_user ON conversation_participants (user_id);

-- seq counts messages within one conversation without gaps: it is handed out
-- under the conversation's row lock, so a reader never misses one that
-- committed late.
CREATE TABLE messages (
    id              UUID PRIMARY KEY,
    conversation_id UUID          NOT NULL REFERENCES conversations (id),
    seq             BIGINT        NOT NULL,
    sender_id       UUID          NOT NULL,
    sender_name     VARCHAR(200)  NOT NULL,
    body            VARCHAR(4000) NOT NULL,
    patient_id      UUID,
    sent_at         TIMESTAMPTZ   NOT NULL,
    CONSTRAINT uq_message_seq UNIQUE (conversation_id, seq)
);

-- A task belongs to a branch. It is one person's, or waits for whoever of a
-- role takes it.
CREATE TABLE tasks (
    id              UUID PRIMARY KEY,
    organization_id UUID          NOT NULL,
    facility_id     UUID          NOT NULL,
    title           VARCHAR(160)  NOT NULL,
    details         VARCHAR(2000),
    priority        VARCHAR(20)   NOT NULL,
    due_at          TIMESTAMPTZ,
    patient_id      UUID,
    assignee_id     UUID,
    assignee_role   VARCHAR(40),
    status          VARCHAR(20)   NOT NULL DEFAULT 'OPEN',
    created_by      UUID          NOT NULL,
    created_by_name VARCHAR(200)  NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL,
    closed_by_name  VARCHAR(200),
    closed_at       TIMESTAMPTZ,
    close_note      VARCHAR(500),
    CONSTRAINT chk_task_priority CHECK (priority IN ('ROUTINE', 'URGENT')),
    CONSTRAINT chk_task_status CHECK (status IN ('OPEN', 'DONE', 'CANCELLED')),
    CONSTRAINT chk_task_assignee CHECK (assignee_id IS NOT NULL OR assignee_role IS NOT NULL),
    CONSTRAINT chk_task_closed CHECK ((status = 'OPEN') = (closed_at IS NULL))
);
CREATE INDEX idx_tasks_assignee ON tasks (assignee_id, facility_id, status);
CREATE INDEX idx_tasks_waiting ON tasks (facility_id, assignee_role) WHERE status = 'OPEN' AND assignee_id IS NULL;
CREATE INDEX idx_tasks_creator ON tasks (created_by, facility_id, status);

CREATE TABLE task_events (
    id       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    task_id  UUID         NOT NULL REFERENCES tasks (id),
    action   VARCHAR(20)  NOT NULL,
    by_id    UUID         NOT NULL,
    by_name  VARCHAR(200) NOT NULL,
    given_to VARCHAR(200),
    note     VARCHAR(500),
    at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT chk_task_action CHECK (action IN ('CREATED', 'TAKEN', 'REASSIGNED', 'DONE', 'CANCELLED'))
);
CREATE INDEX idx_task_events_task ON task_events (task_id, id);

CREATE FUNCTION kept_as_written() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% rows are kept as written', TG_TABLE_NAME;
END
$$ LANGUAGE plpgsql;
CREATE TRIGGER messages_kept BEFORE UPDATE OR DELETE ON messages FOR EACH ROW EXECUTE FUNCTION kept_as_written();
CREATE TRIGGER task_events_kept BEFORE UPDATE OR DELETE ON task_events FOR EACH ROW EXECUTE FUNCTION kept_as_written();
CREATE TRIGGER tasks_not_deleted BEFORE DELETE ON tasks FOR EACH ROW EXECUTE FUNCTION kept_as_written();
CREATE TRIGGER closed_tasks_kept BEFORE UPDATE ON tasks FOR EACH ROW WHEN (OLD.status <> 'OPEN')
    EXECUTE FUNCTION kept_as_written();
