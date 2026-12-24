-- A ticket has no triage level until someone records one. V1 defaulted every
-- ticket to GREEN, which made a patient nobody had assessed look assessed as
-- low priority. Existing rows are left as they are: which of them were really
-- triaged cannot be told now.
ALTER TABLE queue_tickets ALTER COLUMN triage_level DROP DEFAULT;
ALTER TABLE queue_tickets ALTER COLUMN triage_level DROP NOT NULL;
