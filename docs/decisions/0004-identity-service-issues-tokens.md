# 4. The identity service issues the platform's tokens

Date: 2026-12-19
Status: Accepted, reversible

## Context

The architecture and security notes named Keycloak as the OpenID Connect
provider, and the compose file started a Keycloak container. Nothing else was
in place: no realm export, no client registrations, no mapping of
organisation, facility or role into tokens, and no service code calling it.
The identity service had a schema and no code.

The platform needs tokens that carry organisation, active facility, allowed
facilities, roles and permissions, because every service makes its tenancy and
facility decisions from them. It needs lockout, sign-in history, forced
password change, administrator reset, remote sign-out and second factors that
hospital administrators can manage from the platform's own screens.

## Decision

The identity service is the token issuer. It signs RS256 access tokens with a
key from the secret store, publishes the public key set at
`/.well-known/jwks.json`, and owns users, roles, permissions, facility
assignments, sessions, refresh tokens and second factors.

Every other service, and the gateway, verifies tokens against that key set and
checks the issuer claim. None of them calls the identity service per request.

Keycloak stays in the compose file behind an optional profile.

## Consequences

The claims are shaped for this platform and tested end to end.

The identity service is security-critical code that the team maintains. The
parts most often got wrong are covered by tests: constant-cost failure for
unknown users, refresh-token reuse detection, TOTP against the RFC vectors,
encryption of second-factor secrets, and privilege-escalation rules.

Federation remains possible. A hospital that requires sign-in with its own
directory can be served by adding an external-identity login path to the
identity service, which still issues the platform token. That is why
`users.external_subject` exists.

To reverse this decision, configure an external provider to emit the same
claims and point `JWT_JWK_SET_URI` and `JWT_ISSUER` at it. No service other
than identity would change.
