-- Duplicate detection compares phone numbers by their last nine digits, because
-- Ethiopian numbers are written with and without +251 / leading 0. Comparing the
-- raw column meant a phone match could never be found. This keeps a normalised
-- copy, maintained by the application, and backfills existing rows.
ALTER TABLE patients ADD COLUMN phone_normalized VARCHAR(30);

UPDATE patients
   SET phone_normalized = RIGHT(REGEXP_REPLACE(phone, '[^0-9]', '', 'g'), 9)
 WHERE phone IS NOT NULL AND phone <> '';

CREATE INDEX idx_patients_org_phone_norm ON patients (organization_id, phone_normalized)
    WHERE phone_normalized IS NOT NULL;
