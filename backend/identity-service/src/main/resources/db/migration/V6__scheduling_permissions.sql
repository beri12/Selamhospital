-- Scheduling: who keeps doctors' clinic sessions, and who calls patients from
-- the queue. Booking and check-in stay with appointment.manage and queue.manage.
INSERT INTO permissions (id, code, description) VALUES
    (gen_random_uuid(), 'schedule.manage', 'Set up doctors'' clinic sessions'),
    (gen_random_uuid(), 'queue.call',      'Call the next patient from a queue and finish the visit');

-- Organisations that already exist get them on the roles that start with them.
-- SUPER_ADMIN holds every permission.
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code = 'schedule.manage'
WHERE r.code IN ('SUPER_ADMIN', 'HOSPITAL_ADMIN', 'BRANCH_ADMIN')
ON CONFLICT DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code = 'queue.call'
WHERE r.code IN ('SUPER_ADMIN', 'DOCTOR', 'NURSE')
ON CONFLICT DO NOTHING;
