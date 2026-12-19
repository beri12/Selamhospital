CREATE TABLE doctor_schedules (
    id              UUID PRIMARY KEY,
    organization_id UUID        NOT NULL,
    facility_id     UUID        NOT NULL,
    doctor_id       UUID        NOT NULL,
    department_id   UUID        NOT NULL,
    day_of_week     SMALLINT    NOT NULL,
    start_time      TIME        NOT NULL,
    end_time        TIME        NOT NULL,
    slot_minutes    SMALLINT    NOT NULL DEFAULT 20,
    room            VARCHAR(60),
    valid_from      DATE        NOT NULL,
    valid_to        DATE,
    CONSTRAINT chk_schedule_day CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT chk_schedule_times CHECK (end_time > start_time)
);

CREATE TABLE appointment_slots (
    id              UUID PRIMARY KEY,
    organization_id UUID        NOT NULL,
    facility_id     UUID        NOT NULL,
    doctor_id       UUID        NOT NULL,
    slot_start      TIMESTAMPTZ NOT NULL,
    slot_end        TIMESTAMPTZ NOT NULL,
    status          VARCHAR(20) NOT NULL DEFAULT 'FREE',
    CONSTRAINT uq_slot UNIQUE (doctor_id, slot_start),
    CONSTRAINT chk_slot_status CHECK (status IN ('FREE', 'HELD', 'BOOKED', 'BLOCKED'))
);

CREATE INDEX idx_slots_lookup ON appointment_slots (organization_id, facility_id, doctor_id, slot_start);

CREATE TABLE appointments (
    id               UUID PRIMARY KEY,
    organization_id  UUID        NOT NULL,
    facility_id      UUID        NOT NULL,
    patient_id       UUID        NOT NULL,
    doctor_id        UUID        NOT NULL,
    department_id    UUID        NOT NULL,
    slot_id          UUID REFERENCES appointment_slots (id),
    appointment_type VARCHAR(40) NOT NULL,
    scheduled_start  TIMESTAMPTZ NOT NULL,
    scheduled_end    TIMESTAMPTZ NOT NULL,
    status           VARCHAR(30) NOT NULL DEFAULT 'BOOKED',
    reason           TEXT,
    booked_by        UUID,
    booked_channel   VARCHAR(30) NOT NULL DEFAULT 'DESK',
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version          BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT chk_appointment_status CHECK (status IN
        ('BOOKED', 'CHECKED_IN', 'IN_CONSULTATION', 'COMPLETED', 'CANCELLED', 'DID_NOT_ATTEND'))
);

CREATE INDEX idx_appointments_day ON appointments (organization_id, facility_id, scheduled_start);
CREATE INDEX idx_appointments_patient ON appointments (organization_id, patient_id, scheduled_start DESC);

CREATE TABLE queues (
    id              UUID PRIMARY KEY,
    organization_id UUID        NOT NULL,
    facility_id     UUID        NOT NULL,
    department_id   UUID        NOT NULL,
    queue_date      DATE        NOT NULL,
    prefix          VARCHAR(6)  NOT NULL,
    last_number     INTEGER     NOT NULL DEFAULT 0,
    CONSTRAINT uq_queue UNIQUE (facility_id, department_id, queue_date)
);

CREATE TABLE queue_tickets (
    id              UUID PRIMARY KEY,
    queue_id        UUID        NOT NULL REFERENCES queues (id),
    organization_id UUID        NOT NULL,
    patient_id      UUID        NOT NULL,
    appointment_id  UUID REFERENCES appointments (id),
    ticket_number   VARCHAR(20) NOT NULL,
    triage_level    VARCHAR(20) NOT NULL DEFAULT 'GREEN',
    status          VARCHAR(30) NOT NULL DEFAULT 'WAITING',
    issued_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    called_at       TIMESTAMPTZ,
    served_at       TIMESTAMPTZ,
    room            VARCHAR(60),
    CONSTRAINT chk_triage CHECK (triage_level IN ('RED', 'ORANGE', 'YELLOW', 'GREEN', 'BLUE')),
    CONSTRAINT chk_ticket_status CHECK (status IN ('WAITING', 'CALLED', 'IN_ROOM', 'SERVED', 'ABANDONED'))
);

-- The board sorts on triage first and then on arrival, which is the index below.
CREATE INDEX idx_queue_board ON queue_tickets (queue_id, triage_level, issued_at)
    WHERE status IN ('WAITING', 'CALLED');

CREATE TABLE appointment_reminders (
    id             UUID PRIMARY KEY,
    appointment_id UUID        NOT NULL REFERENCES appointments (id) ON DELETE CASCADE,
    channel        VARCHAR(20) NOT NULL,
    send_at        TIMESTAMPTZ NOT NULL,
    sent_at        TIMESTAMPTZ,
    status         VARCHAR(30) NOT NULL DEFAULT 'SCHEDULED'
);

CREATE TABLE outbox_event (
    id              UUID PRIMARY KEY,
    aggregate_type  VARCHAR(80)  NOT NULL,
    aggregate_id    UUID         NOT NULL,
    event_type      VARCHAR(120) NOT NULL,
    event_version   INTEGER      NOT NULL DEFAULT 1,
    organization_id UUID         NOT NULL,
    facility_id     UUID,
    payload         JSONB        NOT NULL,
    correlation_id  VARCHAR(64),
    occurred_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    published_at    TIMESTAMPTZ,
    attempts        INTEGER      NOT NULL DEFAULT 0
);
CREATE INDEX idx_outbox_unpublished ON outbox_event (occurred_at) WHERE published_at IS NULL;

CREATE TABLE processed_event (
    event_id     UUID PRIMARY KEY,
    event_type   VARCHAR(120) NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

