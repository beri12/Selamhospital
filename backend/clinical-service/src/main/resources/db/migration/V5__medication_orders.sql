-- Medication orders name a medicine from the pharmacy's formulary. The clinical
-- service keeps a copy from selam.medicine, so it can refuse a medicine the
-- formulary does not list, use its name, and check its drug class against the
-- patient's allergies.
CREATE TABLE medicine_reference (
    medicine_id        UUID PRIMARY KEY,
    organization_id    UUID         NOT NULL,
    code               VARCHAR(60)  NOT NULL,
    name               VARCHAR(255) NOT NULL,
    unit_of_issue      VARCHAR(40)  NOT NULL,
    drug_class         VARCHAR(80),
    controlled         BOOLEAN      NOT NULL,
    active             BOOLEAN      NOT NULL,
    version            BIGINT       NOT NULL,
    received_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_medicine_reference_code UNIQUE (organization_id, code)
);

-- What was prescribed, as the pharmacy needs it.
ALTER TABLE clinical_orders ADD COLUMN dose VARCHAR(120);
ALTER TABLE clinical_orders ADD COLUMN route VARCHAR(40);
ALTER TABLE clinical_orders ADD COLUMN frequency VARCHAR(120);
ALTER TABLE clinical_orders ADD COLUMN duration_days INTEGER;
ALTER TABLE clinical_orders ADD COLUMN quantity NUMERIC(14, 3);
-- Checked for new orders. Medication orders placed before this change have no
-- dose recorded in these columns, and are left as they are.
ALTER TABLE clinical_orders ADD CONSTRAINT chk_medication_order CHECK (
    order_type <> 'MEDICATION'
    OR (dose IS NOT NULL AND frequency IS NOT NULL AND quantity > 0
        AND (duration_days IS NULL OR duration_days > 0))) NOT VALID;
