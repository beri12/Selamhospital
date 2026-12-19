-- The queue's triage level now follows the clinical service's TriageRecorded
-- events. Which assessment set it, and when, so a late or replayed event
-- never overwrites a newer assessment.
ALTER TABLE queue_tickets ADD COLUMN triage_assessment_id UUID;
ALTER TABLE queue_tickets ADD COLUMN triage_recorded_at TIMESTAMPTZ;
