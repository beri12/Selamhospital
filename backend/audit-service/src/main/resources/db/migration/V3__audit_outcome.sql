-- Whether the recorded action went through: SUCCEEDED, DENIED (authorisation
-- refused it) or FAILED. Rows written before this column existed have none.
ALTER TABLE audit_events ADD COLUMN outcome VARCHAR(20);

-- When the audit service stored the row, as opposed to when the action
-- happened. The gap is how far behind the trail was, which matters when a
-- branch was offline and its rows arrived later.
ALTER TABLE audit_events ADD COLUMN received_at TIMESTAMPTZ NOT NULL DEFAULT NOW();

CREATE INDEX idx_audit_org_time ON audit_events (organization_id, occurred_at DESC);
