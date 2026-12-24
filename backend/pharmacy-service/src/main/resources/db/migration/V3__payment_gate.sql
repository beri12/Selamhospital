-- Payment before dispensing (brief workflow 3).
--
-- Billing charges a medicine when it is verified, and says when the charge is settled: PAID, the invoice paid
-- in full; DEFERRED, released before payment by someone with billing.approve. Nothing is given out until then.
-- BEFORE_GATE marks items verified before this rule existed. Billing charged those when they were given out,
-- and does no longer, so whatever of them is still to be given is not charged.
ALTER TABLE prescription_items ADD COLUMN payment_basis VARCHAR(20);
ALTER TABLE prescription_items ADD COLUMN payment_invoice_number VARCHAR(60);
ALTER TABLE prescription_items ADD COLUMN payment_cleared_by_name VARCHAR(160);
ALTER TABLE prescription_items ADD COLUMN payment_cleared_at TIMESTAMPTZ;
ALTER TABLE prescription_items ADD COLUMN payment_note VARCHAR(500);

UPDATE prescription_items SET payment_basis = 'BEFORE_GATE', payment_cleared_at = now()
WHERE status IN ('VERIFIED', 'PARTIALLY_DISPENSED', 'DISPENSED');

ALTER TABLE prescription_items ADD CONSTRAINT chk_item_payment_basis CHECK (
    payment_basis IS NULL OR payment_basis IN ('PAID', 'DEFERRED', 'BEFORE_GATE'));
ALTER TABLE prescription_items ADD CONSTRAINT chk_item_payment_cleared CHECK (
    (payment_basis IS NULL) = (payment_cleared_at IS NULL));
ALTER TABLE prescription_items ADD CONSTRAINT chk_item_paid_before_given CHECK (
    dispensed_quantity = 0 OR payment_basis IS NOT NULL);
