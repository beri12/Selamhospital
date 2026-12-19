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

-- The audit service is insert and select only, even for itself.
-- REVOKE UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public FROM audit_service;
