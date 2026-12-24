-- Identity's own copy of the organisation's facilities, kept from the
-- organisation service's facility events. Administrators can only assign
-- facilities found here and open, and a facility found here closed is left out
-- of access tokens. Nothing else writes to this table. Same shape as the
-- patient service's table; both are filled by health.selam.hms.common.facility.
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
