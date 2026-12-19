CREATE TABLE users (
    id                UUID PRIMARY KEY,
    organization_id   UUID         NOT NULL,
    username          VARCHAR(160) NOT NULL,
    email             VARCHAR(255),
    phone             VARCHAR(30),
    full_name         VARCHAR(200) NOT NULL,
    password_hash     VARCHAR(255),
    external_subject  VARCHAR(255),
    status            VARCHAR(30)  NOT NULL DEFAULT 'PENDING',
    must_change_password BOOLEAN   NOT NULL DEFAULT TRUE,
    last_login_at     TIMESTAMPTZ,
    failed_attempts   INTEGER      NOT NULL DEFAULT 0,
    locked_until      TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_user_username UNIQUE (organization_id, username),
    CONSTRAINT chk_user_status CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED', 'LOCKED', 'CLOSED'))
);

CREATE TABLE roles (
    id              UUID PRIMARY KEY,
    organization_id UUID         NOT NULL,
    code            VARCHAR(60)  NOT NULL,
    name            VARCHAR(120) NOT NULL,
    description     VARCHAR(400),
    is_clinical     BOOLEAN      NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_role_code UNIQUE (organization_id, code)
);

CREATE TABLE permissions (
    id          UUID PRIMARY KEY,
    code        VARCHAR(100) NOT NULL UNIQUE,
    description VARCHAR(400) NOT NULL
);

CREATE TABLE role_permissions (
    role_id       UUID NOT NULL REFERENCES roles (id) ON DELETE CASCADE,
    permission_id UUID NOT NULL REFERENCES permissions (id) ON DELETE CASCADE,
    PRIMARY KEY (role_id, permission_id)
);

CREATE TABLE user_roles (
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role_id UUID NOT NULL REFERENCES roles (id) ON DELETE CASCADE,
    granted_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    granted_by UUID,
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE user_facility_access (
    user_id     UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    facility_id UUID        NOT NULL,
    is_primary  BOOLEAN     NOT NULL DEFAULT FALSE,
    granted_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (user_id, facility_id)
);

CREATE TABLE mfa_methods (
    id          UUID PRIMARY KEY,
    user_id     UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    method_type VARCHAR(30) NOT NULL,
    secret      VARCHAR(255),
    confirmed   BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_mfa_type CHECK (method_type IN ('TOTP', 'SMS', 'HARDWARE_KEY'))
);

CREATE TABLE access_sessions (
    id             UUID PRIMARY KEY,
    user_id        UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    facility_id    UUID,
    device_id      VARCHAR(120),
    ip_address     VARCHAR(60),
    started_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_seen_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    ended_at       TIMESTAMPTZ,
    end_reason     VARCHAR(40)
);

CREATE TABLE login_attempts (
    id         UUID PRIMARY KEY,
    username   VARCHAR(160) NOT NULL,
    successful BOOLEAN      NOT NULL,
    ip_address VARCHAR(60),
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_login_attempts_user ON login_attempts (username, attempted_at DESC);

CREATE TABLE break_glass_grants (
    id           UUID PRIMARY KEY,
    user_id      UUID        NOT NULL REFERENCES users (id),
    patient_id   UUID        NOT NULL,
    facility_id  UUID        NOT NULL,
    reason       VARCHAR(500) NOT NULL,
    granted_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at   TIMESTAMPTZ NOT NULL,
    reviewed_by  UUID,
    reviewed_at  TIMESTAMPTZ,
    review_outcome VARCHAR(40)
);

CREATE INDEX idx_break_glass_review ON break_glass_grants (granted_at DESC) WHERE reviewed_at IS NULL;

CREATE TABLE outbox_event (
    id              UUID PRIMARY KEY,
    aggregate_type  VARCHAR(80)  NOT NULL,
    aggregate_id    UUID         NOT NULL,
    event_type      VARCHAR(120) NOT NULL,
    event_version   INTEGER      NOT NULL DEFAULT 1,
    organization_id UUID         NOT NULL,
    facility_id     UUID,
    payload         JSONB        NOT NULL,
    correlation_id  VARCHAR(64),
    occurred_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    published_at    TIMESTAMPTZ,
    attempts        INTEGER      NOT NULL DEFAULT 0
);
CREATE INDEX idx_outbox_unpublished ON outbox_event (occurred_at) WHERE published_at IS NULL;

CREATE TABLE processed_event (
    event_id     UUID PRIMARY KEY,
    event_type   VARCHAR(120) NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

