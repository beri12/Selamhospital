-- Run per environment. Each service connects as its own role and can only
-- reach its own database, which is what makes the boundary real rather than a
-- convention.

DO $$
DECLARE
    svc TEXT;
    services TEXT[] := ARRAY[
        'identity', 'organization', 'patient', 'appointment', 'clinical', 'admission',
        'laboratory', 'radiology', 'pharmacy', 'billing', 'insurance', 'inventory',
        'hr', 'telemedicine', 'notification', 'integration', 'audit', 'analytics'];
BEGIN
    FOREACH svc IN ARRAY services LOOP
        EXECUTE format('CREATE ROLE %I LOGIN PASSWORD %L', svc || '_service', 'set_in_secret_manager');
        EXECUTE format('GRANT CONNECT ON DATABASE %I TO %I', svc || '_db', svc || '_service');
        EXECUTE format('REVOKE ALL ON DATABASE %I FROM PUBLIC', svc || '_db');
    END LOOP;
END
$$;

-- The audit trail is insert and select only, even for the audit service. Run in
-- audit_db after its migrations. Not on every table: the outbox publisher marks
-- outbox_event rows as sent, so that table needs UPDATE.
-- REVOKE UPDATE, DELETE, TRUNCATE ON audit_events, audit_events_2026, audit_events_2027,
--     audit_events_default FROM audit_service;
-- GRANT INSERT, SELECT ON audit_events TO audit_service;
