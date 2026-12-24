-- The patient service's own copy of the organisation's facilities, kept from
-- the organisation service's facility events. Registration reads the facility
-- code from here to number MRNs, and refuses facilities it does not know or
-- that are closed. Nothing else writes to this table.
CREATE TABLE facility_reference (
    facility_id     UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    parent_id       UUID,
    code            VARCHAR(40)  NOT NULL,
    name            VARCHAR(160) NOT NULL,
    type            VARCHAR(40)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    -- When the organisation service recorded the event this row reflects. An
    -- older event arriving late never overwrites a newer one.
    source_occurred_at TIMESTAMPTZ NOT NULL,
    received_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_facility_reference_code UNIQUE (organization_id, code)
);
