-- Pharmacy: who keeps the organisation's formulary, the list of medicines
-- doctors can prescribe and the pharmacy can stock.
INSERT INTO permissions (id, code, description) VALUES
    (gen_random_uuid(), 'formulary.manage', 'Keep the formulary of medicines that can be prescribed');

-- Organisations that already exist get it on the roles that start with it.
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code = 'formulary.manage'
WHERE r.code IN ('SUPER_ADMIN', 'PHARMACIST')
ON CONFLICT DO NOTHING;
