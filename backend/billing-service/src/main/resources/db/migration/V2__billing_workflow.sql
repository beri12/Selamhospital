-- Charges from the laboratory and the pharmacy, priced from the organisation's
-- approved tariffs, gathered on an invoice per visit; payments taken by a
-- cashier during a shift, each with a receipt. V1's tables are extended, not
-- replaced; its service_catalog and price_lists are left unused, because the
-- organisation service owns services and prices.

-- From selam.facility, kept by the shared consumer (common/.../facility).
CREATE TABLE facility_reference (
    facility_id        UUID PRIMARY KEY,
    organization_id    UUID         NOT NULL,
    parent_id          UUID,
    code               VARCHAR(40)  NOT NULL,
    name               VARCHAR(160) NOT NULL,
    type               VARCHAR(40)  NOT NULL,
    status             VARCHAR(20)  NOT NULL,
    time_zone          VARCHAR(60),
    source_occurred_at TIMESTAMPTZ  NOT NULL,
    received_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_facility_reference_code UNIQUE (organization_id, code)
);

-- Approved tariffs, from selam.tariff. Only approved prices arrive here; a
-- closed one gets its end date.
CREATE TABLE tariff_reference (
    tariff_id       UUID PRIMARY KEY,
    organization_id UUID          NOT NULL,
    service_id      UUID          NOT NULL,
    service_code    VARCHAR(60)   NOT NULL,
    service_name    VARCHAR(200),
    facility_id     UUID,
    payer_category  VARCHAR(20)   NOT NULL,
    amount          NUMERIC(19, 4) NOT NULL CHECK (amount >= 0),
    currency        CHAR(3)       NOT NULL,
    effective_from  DATE          NOT NULL,
    effective_to    DATE,
    received_at     TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_tariff_reference_lookup ON tariff_reference (organization_id, service_code, payer_category);

-- Invoices: one open invoice per visit, or per walk-in patient at a facility.
-- The currency is the currency of its prices, set when the first line is priced.
-- Its number is given when it is issued, so issued numbers run without gaps.
ALTER TABLE invoices ALTER COLUMN invoice_number DROP NOT NULL;
ALTER TABLE invoices ALTER COLUMN currency DROP NOT NULL;
ALTER TABLE invoices ALTER COLUMN currency DROP DEFAULT;
ALTER TABLE invoices ALTER COLUMN created_at DROP DEFAULT;
ALTER TABLE invoices ALTER COLUMN status DROP DEFAULT;
ALTER TABLE invoices ADD COLUMN issued_by UUID;
ALTER TABLE invoices ADD COLUMN issued_by_name VARCHAR(160);
ALTER TABLE invoices ADD CONSTRAINT chk_invoice_issued CHECK (
    status = 'OPEN' OR (issued_at IS NOT NULL AND issued_by IS NOT NULL AND currency IS NOT NULL
        AND invoice_number IS NOT NULL));
CREATE UNIQUE INDEX uq_invoice_open_encounter ON invoices (encounter_id)
    WHERE status = 'OPEN' AND encounter_id IS NOT NULL;
CREATE UNIQUE INDEX uq_invoice_open_walk_in ON invoices (facility_id, patient_id)
    WHERE status = 'OPEN' AND encounter_id IS NULL;
CREATE INDEX idx_invoices_patient ON invoices (organization_id, patient_id, created_at DESC);

-- A line is priced from the tariff in force on the day of the service. With no
-- approved tariff it waits, unpriced, and the invoice cannot be issued.
ALTER TABLE invoice_lines ALTER COLUMN unit_price DROP NOT NULL;
ALTER TABLE invoice_lines ALTER COLUMN line_total DROP NOT NULL;
ALTER TABLE invoice_lines ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'PRICED';
ALTER TABLE invoice_lines ALTER COLUMN status DROP DEFAULT;
ALTER TABLE invoice_lines ADD COLUMN service_date DATE;
ALTER TABLE invoice_lines ADD COLUMN tariff_id UUID;
ALTER TABLE invoice_lines ADD COLUMN currency CHAR(3);
ALTER TABLE invoice_lines ADD COLUMN added_by UUID;
ALTER TABLE invoice_lines ADD COLUMN added_by_name VARCHAR(160);
ALTER TABLE invoice_lines ADD COLUMN added_at TIMESTAMPTZ;
ALTER TABLE invoice_lines ADD COLUMN position INTEGER NOT NULL DEFAULT 0;
ALTER TABLE invoice_lines ADD CONSTRAINT chk_line_status CHECK (status IN ('PRICED', 'UNPRICED'));
ALTER TABLE invoice_lines ADD CONSTRAINT chk_line_priced CHECK (
    status <> 'PRICED' OR (unit_price IS NOT NULL AND line_total IS NOT NULL));
ALTER TABLE invoice_lines ADD CONSTRAINT chk_line_quantity CHECK (quantity > 0);
CREATE INDEX idx_invoice_lines_invoice ON invoice_lines (invoice_id, position);

-- An issued invoice is what the patient was shown: its lines no longer change.
CREATE FUNCTION invoice_lines_frozen() RETURNS trigger AS $$
DECLARE
    state VARCHAR(30);
BEGIN
    SELECT status INTO state FROM invoices WHERE id = COALESCE(NEW.invoice_id, OLD.invoice_id);
    IF state IS DISTINCT FROM 'OPEN' THEN
        RAISE EXCEPTION 'invoice lines change only while the invoice is open (it is %)', state;
    END IF;
    RETURN COALESCE(NEW, OLD);
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER invoice_lines_frozen BEFORE INSERT OR UPDATE OR DELETE ON invoice_lines
    FOR EACH ROW EXECUTE FUNCTION invoice_lines_frozen();

-- Cashier shifts (V1's cash_registers). One open shift per cashier per facility.
ALTER TABLE cash_registers ADD COLUMN organization_id UUID;
ALTER TABLE cash_registers ADD COLUMN opened_by_name VARCHAR(160);
ALTER TABLE cash_registers ADD COLUMN closed_by_name VARCHAR(160);
ALTER TABLE cash_registers ADD COLUMN variance_note VARCHAR(500);
ALTER TABLE cash_registers ALTER COLUMN opened_at DROP DEFAULT;
ALTER TABLE cash_registers ADD CONSTRAINT chk_float CHECK (opening_float >= 0);
ALTER TABLE cash_registers ADD CONSTRAINT chk_shift_closed CHECK (
    closed_at IS NULL OR (closed_by IS NOT NULL AND counted_cash IS NOT NULL AND expected_cash IS NOT NULL
        AND variance = counted_cash - expected_cash));
ALTER TABLE cash_registers ADD CONSTRAINT chk_shift_variance_note CHECK (
    closed_at IS NULL OR variance = 0 OR variance_note IS NOT NULL);
CREATE UNIQUE INDEX uq_shift_open ON cash_registers (facility_id, opened_by) WHERE closed_at IS NULL;

-- Payments: each a receipt, taken in a shift. Kept as taken.
ALTER TABLE payments ADD COLUMN receipt_number VARCHAR(60);
ALTER TABLE payments ADD COLUMN taken_by_name VARCHAR(160);
ALTER TABLE payments ADD COLUMN tendered NUMERIC(19, 4);
ALTER TABLE payments ADD COLUMN change_given NUMERIC(19, 4);
ALTER TABLE payments ALTER COLUMN created_at DROP DEFAULT;
ALTER TABLE payments ALTER COLUMN currency DROP DEFAULT;
ALTER TABLE payments ADD CONSTRAINT chk_payment_receipt CHECK (
    status <> 'SUCCEEDED' OR (receipt_number IS NOT NULL AND cash_register_id IS NOT NULL AND taken_by IS NOT NULL));
ALTER TABLE payments ADD CONSTRAINT chk_payment_cash CHECK (
    payment_method <> 'CASH' OR (tendered >= amount AND change_given = tendered - amount));
ALTER TABLE payments ADD CONSTRAINT chk_payment_reference CHECK (
    payment_method = 'CASH' OR provider_reference IS NOT NULL);
ALTER TABLE payments ADD CONSTRAINT fk_payment_shift FOREIGN KEY (cash_register_id) REFERENCES cash_registers (id);
CREATE UNIQUE INDEX uq_payment_receipt ON payments (facility_id, receipt_number);
CREATE INDEX idx_payments_invoice ON payments (invoice_id);
CREATE INDEX idx_payments_shift ON payments (cash_register_id);

CREATE FUNCTION billing_ledger_guard() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% rows are kept as written', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER payments_kept BEFORE UPDATE OR DELETE ON payments
    FOR EACH ROW EXECUTE FUNCTION billing_ledger_guard();
CREATE TRIGGER invoices_not_deleted BEFORE DELETE ON invoices
    FOR EACH ROW EXECUTE FUNCTION billing_ledger_guard();

-- Invoice and receipt numbers run per facility and year.
CREATE TABLE number_sequences (
    facility_id UUID        NOT NULL,
    kind        VARCHAR(20) NOT NULL,
    year        INTEGER     NOT NULL,
    last_value  BIGINT      NOT NULL,
    PRIMARY KEY (facility_id, kind, year)
);
