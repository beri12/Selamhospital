-- Nursing: observations on the ward, and giving medicines against the
-- medication administration record.
INSERT INTO permissions (id, code, description) VALUES
    (gen_random_uuid(), 'observation.record', 'Record ward observations and their early warning score'),
    (gen_random_uuid(), 'medication.administer', 'Record medicines given or not given, and witness controlled ones');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'observation.record'
WHERE r.code IN ('SUPER_ADMIN', 'NURSE', 'DOCTOR', 'MEDICAL_DIRECTOR')
ON CONFLICT DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'medication.administer'
WHERE r.code IN ('SUPER_ADMIN', 'NURSE')
ON CONFLICT DO NOTHING;
