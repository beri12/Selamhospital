-- Inpatient admission: who requests it, who runs the wards' beds, who sets up wards.
INSERT INTO permissions (id, code, description) VALUES
    (gen_random_uuid(), 'admission.request', 'Ask for a patient to be admitted'),
    (gen_random_uuid(), 'admission.manage', 'Admit patients to beds, transfer and discharge them'),
    (gen_random_uuid(), 'ward.manage', 'Set up wards and their beds');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'admission.request'
WHERE r.code IN ('SUPER_ADMIN', 'DOCTOR', 'MEDICAL_DIRECTOR')
ON CONFLICT DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'admission.manage'
WHERE r.code IN ('SUPER_ADMIN', 'HOSPITAL_ADMIN', 'BRANCH_ADMIN', 'NURSE')
ON CONFLICT DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'ward.manage'
WHERE r.code IN ('SUPER_ADMIN', 'HOSPITAL_ADMIN')
ON CONFLICT DO NOTHING;
