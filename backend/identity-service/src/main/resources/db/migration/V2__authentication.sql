-- Authentication: organisation reference, refresh tokens, richer login and
-- session history, TOTP replay protection, and the permission catalogue.

-- The organisation service owns organisations. Identity keeps the minimum it
-- needs to resolve a login: the identifier, the code typed at sign-in, and
-- whether sign-in is allowed. It is created by bootstrap or by the platform
-- administrator, and will later be fed by OrganizationCreated events.
CREATE TABLE organizations_ref (
    id         UUID PRIMARY KEY,
    code       VARCHAR(40)  NOT NULL,
    name       VARCHAR(200) NOT NULL,
    status     VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_org_code UNIQUE (code),
    CONSTRAINT chk_org_status CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);

ALTER TABLE users ADD COLUMN password_changed_at TIMESTAMPTZ;
ALTER TABLE users ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
CREATE INDEX idx_users_org_status ON users (organization_id, status);

ALTER TABLE login_attempts ADD COLUMN organization_id UUID;
ALTER TABLE login_attempts ADD COLUMN user_id UUID;
ALTER TABLE login_attempts ADD COLUMN failure_reason VARCHAR(60);
ALTER TABLE login_attempts ADD COLUMN user_agent VARCHAR(255);
CREATE INDEX idx_login_attempts_user_id ON login_attempts (user_id, attempted_at DESC);

ALTER TABLE access_sessions ADD COLUMN organization_id UUID;
ALTER TABLE access_sessions ADD COLUMN user_agent VARCHAR(255);
ALTER TABLE access_sessions ADD COLUMN mfa_verified BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX idx_sessions_user_active ON access_sessions (user_id) WHERE ended_at IS NULL;

-- Secrets are stored encrypted, which needs more room than the raw value.
ALTER TABLE mfa_methods ALTER COLUMN secret TYPE VARCHAR(512);
ALTER TABLE mfa_methods ADD COLUMN confirmed_at TIMESTAMPTZ;
-- The last TOTP time step accepted, so a code cannot be replayed.
ALTER TABLE mfa_methods ADD COLUMN last_used_step BIGINT;
CREATE UNIQUE INDEX uq_mfa_one_per_type ON mfa_methods (user_id, method_type);

-- Refresh tokens are opaque random values. Only their SHA-256 hash is stored.
-- Each use rotates the token; presenting a rotated token again means it was
-- copied, and the whole session is revoked.
CREATE TABLE refresh_tokens (
    id          UUID PRIMARY KEY,
    session_id  UUID        NOT NULL REFERENCES access_sessions (id) ON DELETE CASCADE,
    user_id     UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash  CHAR(64)    NOT NULL,
    issued_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at  TIMESTAMPTZ NOT NULL,
    rotated_at  TIMESTAMPTZ,
    revoked_at  TIMESTAMPTZ,
    CONSTRAINT uq_refresh_token_hash UNIQUE (token_hash)
);
CREATE INDEX idx_refresh_tokens_session ON refresh_tokens (session_id);

-- Permission catalogue. Codes are stable; roles map to them per organisation.
INSERT INTO permissions (id, code, description) VALUES
    (gen_random_uuid(), 'user.read',            'View user accounts'),
    (gen_random_uuid(), 'user.manage',          'Create, suspend and update user accounts'),
    (gen_random_uuid(), 'role.manage',          'Change the permissions held by a role'),
    (gen_random_uuid(), 'facility.manage',      'Manage hospitals, branches and departments'),
    (gen_random_uuid(), 'patient.register',     'Register patients and issue record numbers'),
    (gen_random_uuid(), 'patient.read',         'Read patient demographics'),
    (gen_random_uuid(), 'patient.update',       'Update patient demographics'),
    (gen_random_uuid(), 'patient.merge',        'Merge duplicate patient records'),
    (gen_random_uuid(), 'appointment.manage',   'Book, reschedule and cancel appointments'),
    (gen_random_uuid(), 'queue.manage',         'Check in patients and manage queues'),
    (gen_random_uuid(), 'triage.record',        'Record triage assessments and vital signs'),
    (gen_random_uuid(), 'encounter.document',   'Document consultations, diagnoses and notes'),
    (gen_random_uuid(), 'encounter.sign',       'Sign clinical encounters'),
    (gen_random_uuid(), 'order.place',          'Place laboratory, imaging and procedure orders'),
    (gen_random_uuid(), 'prescription.write',   'Write prescriptions'),
    (gen_random_uuid(), 'lab.process',          'Collect, receive and process specimens'),
    (gen_random_uuid(), 'lab.verify',           'Verify and release laboratory results'),
    (gen_random_uuid(), 'imaging.report',       'Report and approve imaging studies'),
    (gen_random_uuid(), 'pharmacy.dispense',    'Verify prescriptions and dispense medicine'),
    (gen_random_uuid(), 'stock.manage',         'Receive, transfer and adjust stock'),
    (gen_random_uuid(), 'billing.invoice',      'Create and view invoices'),
    (gen_random_uuid(), 'billing.collect',      'Take payments and issue receipts'),
    (gen_random_uuid(), 'billing.approve',      'Approve discounts, refunds and adjustments'),
    (gen_random_uuid(), 'insurance.manage',     'Manage eligibility, preauthorisation and claims'),
    (gen_random_uuid(), 'procurement.manage',   'Raise and approve purchase orders'),
    (gen_random_uuid(), 'hr.manage',            'Manage staff records and schedules'),
    (gen_random_uuid(), 'audit.read',           'Read the audit trail'),
    (gen_random_uuid(), 'report.read',          'Read operational and financial reports'),
    (gen_random_uuid(), 'self.records.read',    'Read one''s own released records (patients and guardians)');
