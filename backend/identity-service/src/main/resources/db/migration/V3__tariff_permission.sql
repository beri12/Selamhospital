-- Pricing services is its own permission, separate from approving prices
-- (billing.approve), so that drafting and approving a tariff can sit with
-- different people.
INSERT INTO permissions (id, code, description) VALUES
    (gen_random_uuid(), 'tariff.manage', 'Maintain the service catalogue and draft prices');

-- Organisations that already exist get it on the roles that start with it.
-- SUPER_ADMIN holds every permission.
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code = 'tariff.manage'
WHERE r.code IN ('SUPER_ADMIN', 'HOSPITAL_ADMIN', 'ACCOUNTANT')
ON CONFLICT DO NOTHING;
