-- Payment before dispensing.
--
-- A medicine is charged when a pharmacist verifies it, and the pharmacy gives it out once billing says the
-- charge is settled: the invoice paid in full, or payment deferred by someone with billing.approve.
-- A deferral is that decision on record. It does not change what is owed.
CREATE TABLE payment_deferrals (
    id               UUID PRIMARY KEY,
    invoice_id       UUID         NOT NULL REFERENCES invoices (id),
    organization_id  UUID         NOT NULL,
    facility_id      UUID         NOT NULL,
    reason           VARCHAR(500) NOT NULL,
    charges          INTEGER      NOT NULL,
    deferred_by      UUID         NOT NULL,
    deferred_by_name VARCHAR(160) NOT NULL,
    deferred_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT chk_deferral_reason CHECK (length(btrim(reason)) >= 5),
    CONSTRAINT chk_deferral_charges CHECK (charges > 0)
);
CREATE INDEX idx_deferrals_invoice ON payment_deferrals (invoice_id, deferred_at);
CREATE TRIGGER payment_deferrals_kept BEFORE UPDATE OR DELETE ON payment_deferrals
    FOR EACH ROW EXECUTE FUNCTION billing_ledger_guard();
