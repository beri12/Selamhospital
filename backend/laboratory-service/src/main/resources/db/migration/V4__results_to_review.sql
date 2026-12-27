-- A doctor's released results that still need their review.
CREATE INDEX idx_lab_orders_to_review ON lab_orders (organization_id, facility_id, ordering_clinician_id)
    WHERE released_at IS NOT NULL AND (reviewed_at IS NULL OR reviewed_at < released_at);
