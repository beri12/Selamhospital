-- Radiology: the radiographer performs examinations; the radiologist reports
-- them and, with the hospital administrator, keeps the list of examinations.
INSERT INTO permissions (id, code, description) VALUES
    (gen_random_uuid(), 'imaging.perform',          'Schedule and perform imaging examinations, and record contrast'),
    (gen_random_uuid(), 'imaging.catalogue.manage', 'Keep the list of imaging examinations offered');

-- Existing organisations get the new role.
INSERT INTO roles (id, organization_id, code, name, description, is_clinical)
SELECT gen_random_uuid(), o.organization_id, 'RADIOGRAPHER', 'Radiographer', NULL, TRUE
FROM (SELECT DISTINCT organization_id FROM roles) o
ON CONFLICT (organization_id, code) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code IN ('patient.read', 'imaging.perform')
WHERE r.code = 'RADIOGRAPHER'
ON CONFLICT DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'imaging.perform'
WHERE r.code IN ('SUPER_ADMIN', 'RADIOLOGIST')
ON CONFLICT DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'imaging.catalogue.manage'
WHERE r.code IN ('SUPER_ADMIN', 'RADIOLOGIST', 'HOSPITAL_ADMIN')
ON CONFLICT DO NOTHING;
