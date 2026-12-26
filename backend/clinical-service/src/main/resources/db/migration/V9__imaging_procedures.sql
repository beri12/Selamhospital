-- Imaging orders name an examination from radiology's catalogue. The clinical
-- service keeps a copy from selam.imaging-procedure, so it can refuse an
-- examination radiology does not offer and use radiology's name for it.
CREATE TABLE imaging_procedure_reference (
    procedure_id    UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    code            VARCHAR(60)  NOT NULL,
    name            VARCHAR(255) NOT NULL,
    modality        VARCHAR(4)   NOT NULL,
    contrast        VARCHAR(10)  NOT NULL,
    active          BOOLEAN      NOT NULL,
    version         BIGINT       NOT NULL,
    received_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_imaging_procedure_reference_code UNIQUE (organization_id, code)
);
