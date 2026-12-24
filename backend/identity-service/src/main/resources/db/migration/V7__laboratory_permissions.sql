-- Laboratory: who collects specimens, and who keeps the laboratory's test
-- catalogue with its reference and critical ranges.
INSERT INTO permissions (id, code, description) VALUES
    (gen_random_uuid(), 'lab.collect',          'Collect specimens for laboratory orders'),
    (gen_random_uuid(), 'lab.catalogue.manage', 'Keep the laboratory test catalogue and its reference ranges');

-- Organisations that already exist get them on the roles that start with them.
-- SUPER_ADMIN holds every permission.
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code = 'lab.collect'
WHERE r.code IN ('SUPER_ADMIN', 'NURSE', 'LAB_TECHNICIAN', 'PATHOLOGIST')
ON CONFLICT DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code = 'lab.catalogue.manage'
WHERE r.code IN ('SUPER_ADMIN', 'PATHOLOGIST')
ON CONFLICT DO NOTHING;
