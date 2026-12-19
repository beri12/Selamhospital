-- Patient registry, first migration.
-- Every table carries organization_id. Facility owned rows also carry facility_id.

CREATE TABLE patients (
    id                      UUID PRIMARY KEY,
    organization_id         UUID         NOT NULL,
    primary_facility_id     UUID,
    first_name              VARCHAR(100) NOT NULL,
    middle_name             VARCHAR(100),
    last_name               VARCHAR(100) NOT NULL,
    date_of_birth           DATE,
    date_of_birth_estimated BOOLEAN      NOT NULL DEFAULT FALSE,
    sex                     VARCHAR(30),
    phone                   VARCHAR(30),
    email                   VARCHAR(255),
    national_identifier     VARCHAR(100),
    preferred_language      VARCHAR(30),
    status                  VARCHAR(30)  NOT NULL DEFAULT 'ACTIVE',
    merged_into_id          UUID REFERENCES patients (id),
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    created_by              UUID,
    updated_at              TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_by              UUID,
    version                 BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT chk_patient_status CHECK (status IN ('ACTIVE', 'INACTIVE', 'DECEASED', 'MERGED')),
    CONSTRAINT chk_patient_sex CHECK (sex IS NULL OR sex IN ('FEMALE', 'MALE', 'OTHER', 'NOT_RECORDED'))
);

CREATE INDEX idx_patients_org_name ON patients (organization_id, lower(last_name), lower(first_name));
CREATE INDEX idx_patients_org_phone ON patients (organization_id, phone) WHERE phone IS NOT NULL;
CREATE INDEX idx_patients_org_national_id ON patients (organization_id, national_identifier)
    WHERE national_identifier IS NOT NULL;
CREATE INDEX idx_patients_facility ON patients (organization_id, primary_facility_id);

CREATE TABLE patient_identifiers (
    id               UUID PRIMARY KEY,
    patient_id       UUID         NOT NULL REFERENCES patients (id) ON DELETE CASCADE,
    facility_id      UUID,
    identifier_type  VARCHAR(40)  NOT NULL,
    identifier_value VARCHAR(120) NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_identifier_type CHECK (identifier_type IN
        ('MRN', 'MASTER', 'FAYDA', 'PASSPORT', 'INSURANCE_MEMBER', 'LEGACY_PAPER'))
);

-- An MRN is unique inside a facility. A master or national identifier is unique overall.
CREATE UNIQUE INDEX uq_identifier_facility_scoped
    ON patient_identifiers (facility_id, identifier_type, identifier_value)
    WHERE facility_id IS NOT NULL;
CREATE UNIQUE INDEX uq_identifier_global
    ON patient_identifiers (identifier_type, identifier_value)
    WHERE facility_id IS NULL;
CREATE INDEX idx_identifier_patient ON patient_identifiers (patient_id);

CREATE TABLE patient_contacts (
    id            UUID PRIMARY KEY,
    patient_id    UUID         NOT NULL REFERENCES patients (id) ON DELETE CASCADE,
    contact_type  VARCHAR(30)  NOT NULL,
    contact_value VARCHAR(255) NOT NULL,
    relationship  VARCHAR(60),
    is_primary    BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE patient_addresses (
    id          UUID PRIMARY KEY,
    patient_id  UUID        NOT NULL REFERENCES patients (id) ON DELETE CASCADE,
    region      VARCHAR(80),
    zone        VARCHAR(80),
    woreda      VARCHAR(80),
    kebele      VARCHAR(80),
    house_number VARCHAR(40),
    line        VARCHAR(255),
    is_current  BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE patient_consents (
    id           UUID PRIMARY KEY,
    patient_id   UUID        NOT NULL REFERENCES patients (id) ON DELETE CASCADE,
    consent_type VARCHAR(60) NOT NULL,
    granted      BOOLEAN     NOT NULL,
    granted_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    recorded_by  UUID        NOT NULL,
    expires_at   TIMESTAMPTZ
);

CREATE TABLE patient_merge_requests (
    id                   UUID PRIMARY KEY,
    organization_id      UUID        NOT NULL,
    surviving_patient_id UUID        NOT NULL REFERENCES patients (id),
    duplicate_patient_id UUID        NOT NULL REFERENCES patients (id),
    reason               VARCHAR(500) NOT NULL,
    requested_by         UUID        NOT NULL,
    requested_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    approved_by          UUID,
    approved_at          TIMESTAMPTZ,
    status               VARCHAR(30) NOT NULL DEFAULT 'PENDING'
);

-- Facility scoped medical record number sequence.
CREATE TABLE mrn_sequence (
    facility_id UUID PRIMARY KEY,
    last_value  BIGINT NOT NULL DEFAULT 0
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
