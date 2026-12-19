-- Every card printed for a patient. A card is never "edited": a lost, damaged
-- or outdated card is replaced by a new issue, and the reason is kept, so the
-- record shows how many cards a person has had and who printed each one.
CREATE TABLE patient_card_issues (
    id                UUID PRIMARY KEY,
    organization_id   UUID         NOT NULL,
    patient_id        UUID         NOT NULL REFERENCES patients (id),
    facility_id       UUID         NOT NULL,
    issue_number      INTEGER      NOT NULL,
    reason            VARCHAR(30)  NOT NULL,
    master_identifier VARCHAR(120) NOT NULL,
    mrn               VARCHAR(120),
    issued_by         UUID         NOT NULL,
    issued_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_card_reason CHECK (reason IN ('FIRST', 'LOST', 'DAMAGED', 'DETAILS_CHANGED')),
    CONSTRAINT chk_card_first CHECK ((reason = 'FIRST') = (issue_number = 1)),
    CONSTRAINT uq_card_issue_number UNIQUE (patient_id, issue_number)
);

CREATE INDEX idx_card_issues_patient ON patient_card_issues (organization_id, patient_id, issue_number DESC);
