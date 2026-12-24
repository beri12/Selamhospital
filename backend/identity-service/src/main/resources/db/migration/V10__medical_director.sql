-- Break-glass review. Every emergency opening of a patient's record is
-- reviewed by a medical director, who also works as a doctor.
INSERT INTO permissions (id, code, description) VALUES
    (gen_random_uuid(), 'access.review', 'Review emergency (break-glass) access to patient records');

-- Existing organisations get the new role, with a doctor's permissions and the review.
INSERT INTO roles (id, organization_id, code, name, description, is_clinical)
SELECT gen_random_uuid(), o.organization_id, 'MEDICAL_DIRECTOR', 'Medical director', NULL, TRUE
FROM (SELECT DISTINCT organization_id FROM roles) o
ON CONFLICT (organization_id, code) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code IN ('patient.read', 'patient.register', 'triage.record', 'encounter.document',
                                 'encounter.sign', 'order.place', 'prescription.write', 'queue.call',
                                 'access.review')
WHERE r.code = 'MEDICAL_DIRECTOR'
ON CONFLICT DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code = 'access.review'
WHERE r.code = 'SUPER_ADMIN'
ON CONFLICT DO NOTHING;
