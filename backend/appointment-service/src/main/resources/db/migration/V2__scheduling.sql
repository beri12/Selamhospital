-- Scheduling, booking and the reception queue on top of the V1 tables, and the
-- reference copies they check against. Nothing had used V1 yet.

-- Reference copies, kept from other services' compacted topics. Nothing else
-- writes to them.

-- From selam.facility (health.selam.hms.common.facility).
CREATE TABLE facility_reference (
    facility_id     UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    parent_id       UUID,
    code            VARCHAR(40)  NOT NULL,
    name            VARCHAR(160) NOT NULL,
    type            VARCHAR(40)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    time_zone       VARCHAR(60),
    source_occurred_at TIMESTAMPTZ NOT NULL,
    received_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_facility_reference_code UNIQUE (organization_id, code)
);

-- From selam.department.
CREATE TABLE department_reference (
    department_id   UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    facility_id     UUID         NOT NULL,
    code            VARCHAR(40)  NOT NULL,
    name            VARCHAR(160) NOT NULL,
    type            VARCHAR(30)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    source_occurred_at TIMESTAMPTZ NOT NULL,
    received_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_department_reference_facility ON department_reference (facility_id);

-- From selam.staff: who works where, with which roles. Names only; no contact
-- details are sent.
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

-- Schedules: one weekly clinic session of one doctor. Ended by giving it a
-- last day; never deleted, since appointments point at the slots it made.
ALTER TABLE doctor_schedules
    ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    ADD COLUMN created_by UUID        NOT NULL,
    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    ADD COLUMN updated_by UUID        NOT NULL,
    ADD CONSTRAINT chk_schedule_slot CHECK (slot_minutes BETWEEN 5 AND 240),
    ADD CONSTRAINT chk_schedule_validity CHECK (valid_to IS NULL OR valid_to >= valid_from);
CREATE INDEX idx_schedules_doctor ON doctor_schedules (doctor_id, day_of_week);
CREATE INDEX idx_schedules_facility ON doctor_schedules (organization_id, facility_id);

-- A slot row exists only while a slot is taken. Its unique key on doctor and
-- start is what makes double booking impossible, at any facility, however
-- many desks book at once. Free slots are worked out from the schedules.
ALTER TABLE appointment_slots
    ADD COLUMN schedule_id UUID NOT NULL REFERENCES doctor_schedules (id);

ALTER TABLE appointments
    ADD COLUMN schedule_id     UUID REFERENCES doctor_schedules (id),
    ADD COLUMN room            VARCHAR(60),
    ADD COLUMN cancel_reason   TEXT,
    ADD COLUMN checked_in_at   TIMESTAMPTZ,
    ADD COLUMN status_changed_at TIMESTAMPTZ,
    ADD COLUMN status_changed_by UUID,
    ADD CONSTRAINT chk_appointment_type CHECK (appointment_type IN
        ('CONSULTATION', 'FOLLOW_UP', 'REVIEW', 'PROCEDURE')),
    ADD CONSTRAINT chk_appointment_channel CHECK (booked_channel IN ('DESK', 'PHONE', 'PATIENT_APP'));
-- One patient cannot hold two live appointments starting at the same moment.
CREATE UNIQUE INDEX uq_appointment_patient_start ON appointments (patient_id, scheduled_start)
    WHERE status IN ('BOOKED', 'CHECKED_IN', 'IN_CONSULTATION');
CREATE INDEX idx_appointments_doctor_day ON appointments (doctor_id, scheduled_start);

ALTER TABLE queues ADD CONSTRAINT chk_queue_number CHECK (last_number >= 0);

ALTER TABLE queue_tickets
    ADD COLUMN called_by  UUID,
    ADD COLUMN ended_at   TIMESTAMPTZ,
    ADD COLUMN issued_by  UUID NOT NULL,
    ADD CONSTRAINT uq_ticket_number UNIQUE (queue_id, ticket_number);
-- A checked-in appointment has one ticket, and a patient waits in a queue once.
CREATE UNIQUE INDEX uq_ticket_appointment ON queue_tickets (appointment_id) WHERE appointment_id IS NOT NULL;
CREATE UNIQUE INDEX uq_ticket_patient_waiting ON queue_tickets (queue_id, patient_id)
    WHERE status IN ('WAITING', 'CALLED', 'IN_ROOM');

-- Reminders need the notification service; nothing schedules them yet.
COMMENT ON TABLE appointment_reminders IS 'Not used yet: reminders need the notification service.';
