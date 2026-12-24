-- MFA enforcement: when a user was first found to need an authenticator and
-- had none. The grace period to enrol runs from here. Cleared never: once set
-- it stays, so removing an authenticator does not start a new grace period.
ALTER TABLE users ADD COLUMN mfa_required_since timestamptz;
