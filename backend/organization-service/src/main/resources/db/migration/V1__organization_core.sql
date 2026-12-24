-- Organisation service: the organisation's profile, its facilities, departments
-- and locations, the catalogue of billable services, and their tariffs.
--
-- The organisation itself is created by the identity service, which issues the
-- tokens that carry organization_id. This service keeps the organisation's
-- profile keyed by that identifier.

CREATE TABLE organization_profiles (
    organization_id  UUID PRIMARY KEY,
    legal_name       VARCHAR(200) NOT NULL,
    display_name     VARCHAR(160) NOT NULL,
    country_code     CHAR(2)      NOT NULL CHECK (country_code ~ '^[A-Z]{2}$'),
    default_currency CHAR(3)      NOT NULL CHECK (default_currency ~ '^[A-Z]{3}$'),
    time_zone        VARCHAR(60)  NOT NULL,
    tax_identifier   VARCHAR(60),
    phone            VARCHAR(40),
    email            VARCHAR(160),
    address          VARCHAR(400),
    version          BIGINT       NOT NULL DEFAULT 0,
    updated_at       TIMESTAMPTZ  NOT NULL,
    updated_by       UUID         NOT NULL
);

CREATE TABLE facilities (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    parent_id       UUID REFERENCES facilities (id),
    code            VARCHAR(40)  NOT NULL,
    name            VARCHAR(160) NOT NULL,
    facility_type   VARCHAR(30)  NOT NULL CHECK (facility_type IN
                        ('HOSPITAL', 'BRANCH', 'CLINIC', 'SPECIALTY_CENTRE', 'LABORATORY', 'PHARMACY')),
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    region          VARCHAR(80),
    city            VARCHAR(80),
    sub_city        VARCHAR(80),
    woreda          VARCHAR(40),
    address_line    VARCHAR(200),
    phone           VARCHAR(40),
    email           VARCHAR(160),
    licence_number  VARCHAR(80),
    time_zone       VARCHAR(60)  NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL,
    created_by      UUID         NOT NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    updated_by      UUID         NOT NULL,
    CONSTRAINT uq_facility_code UNIQUE (organization_id, code),
    -- A hospital is the top of its tree; everything else may sit under one.
    CONSTRAINT ck_facility_parent CHECK (facility_type <> 'HOSPITAL' OR parent_id IS NULL)
);

CREATE INDEX idx_facilities_org ON facilities (organization_id, status);
CREATE INDEX idx_facilities_parent ON facilities (parent_id);

CREATE TABLE departments (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    facility_id     UUID         NOT NULL REFERENCES facilities (id),
    code            VARCHAR(40)  NOT NULL,
    name            VARCHAR(160) NOT NULL,
    department_type VARCHAR(30)  NOT NULL CHECK (department_type IN
                        ('CLINICAL', 'DIAGNOSTIC', 'PHARMACY', 'NURSING', 'SUPPORT', 'ADMINISTRATIVE', 'FINANCE')),
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    version         BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL,
    created_by      UUID         NOT NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    updated_by      UUID         NOT NULL,
    CONSTRAINT uq_department_code UNIQUE (facility_id, code)
);

CREATE INDEX idx_departments_facility ON departments (facility_id, status);

-- Rooms, counters, bays and wards. Beds belong to the admission service.
CREATE TABLE locations (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    facility_id     UUID         NOT NULL REFERENCES facilities (id),
    department_id   UUID         NOT NULL REFERENCES departments (id),
    code            VARCHAR(40)  NOT NULL,
    name            VARCHAR(160) NOT NULL,
    location_type   VARCHAR(30)  NOT NULL CHECK (location_type IN
                        ('RECEPTION_DESK', 'TRIAGE_BAY', 'CONSULTATION_ROOM', 'WARD', 'THEATRE',
                         'LAB_BENCH', 'SAMPLE_COLLECTION', 'IMAGING_ROOM', 'PHARMACY_COUNTER',
                         'CASHIER_COUNTER', 'OFFICE', 'OTHER')),
    capacity        INTEGER      CHECK (capacity IS NULL OR capacity >= 0),
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    version         BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL,
    created_by      UUID         NOT NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    updated_by      UUID         NOT NULL,
    CONSTRAINT uq_location_code UNIQUE (facility_id, code)
);

CREATE INDEX idx_locations_department ON locations (department_id, status);

-- What the organisation charges for. Prices live in tariffs.
CREATE TABLE billable_services (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    code            VARCHAR(40)  NOT NULL,
    name            VARCHAR(200) NOT NULL,
    category        VARCHAR(30)  NOT NULL CHECK (category IN
                        ('REGISTRATION', 'CONSULTATION', 'LABORATORY', 'IMAGING', 'PROCEDURE',
                         'BED_DAY', 'NURSING', 'PHARMACY_FEE', 'OTHER')),
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    version         BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL,
    created_by      UUID         NOT NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    updated_by      UUID         NOT NULL,
    CONSTRAINT uq_service_code UNIQUE (organization_id, code)
);

-- A price for a service, for one payer category, from a date. A facility-specific
-- tariff takes precedence over the organisation-wide one. A tariff takes effect
-- only once approved by someone other than the person who drafted it.
CREATE TABLE tariffs (
    id              UUID PRIMARY KEY,
    organization_id UUID          NOT NULL,
    service_id      UUID          NOT NULL REFERENCES billable_services (id),
    facility_id     UUID REFERENCES facilities (id),
    payer_category  VARCHAR(20)   NOT NULL CHECK (payer_category IN ('CASH', 'INSURANCE', 'CORPORATE', 'STAFF')),
    amount          NUMERIC(19,4) NOT NULL CHECK (amount >= 0),
    currency        CHAR(3)       NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    effective_from  DATE          NOT NULL,
    effective_to    DATE,
    status          VARCHAR(20)   NOT NULL CHECK (status IN ('DRAFT', 'APPROVED', 'REJECTED')),
    reason          VARCHAR(400)  NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL,
    created_by      UUID          NOT NULL,
    decided_at      TIMESTAMPTZ,
    decided_by      UUID,
    decision_note   VARCHAR(400),
    version         BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_tariff_dates CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT ck_tariff_decision CHECK (
        (status = 'DRAFT' AND decided_by IS NULL)
        OR (status <> 'DRAFT' AND decided_by IS NOT NULL AND decided_at IS NOT NULL)),
    -- Maker and checker are different people.
    CONSTRAINT ck_tariff_maker_checker CHECK (decided_by IS NULL OR decided_by <> created_by)
);

CREATE INDEX idx_tariffs_lookup ON tariffs (organization_id, service_id, payer_category, effective_from)
    WHERE status = 'APPROVED';
CREATE INDEX idx_tariffs_status ON tariffs (organization_id, status);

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
