-- Laboratory orders name a test from the laboratory's catalogue. The clinical
-- service keeps a copy from selam.lab-test, so it can refuse a test the
-- laboratory does not offer and use the laboratory's name for it.
CREATE TABLE lab_test_reference (
    test_id            UUID PRIMARY KEY,
    organization_id    UUID         NOT NULL,
    code               VARCHAR(60)  NOT NULL,
    name               VARCHAR(255) NOT NULL,
    specimen_type      VARCHAR(60)  NOT NULL,
    active             BOOLEAN      NOT NULL,
    version            BIGINT       NOT NULL,
    received_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_lab_test_reference_code UNIQUE (organization_id, code)
);

-- The ordering clinician's name, kept beside their id as the token gave it.
ALTER TABLE clinical_orders ADD COLUMN ordered_by_name VARCHAR(160);
