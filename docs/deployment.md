# Deployment

## Topology

Central cloud carries identity, organisation, cross branch patient identity,
analytics, central integrations, AI, notification orchestration and backup.
Each hospital carries a local gateway, the essential clinical services, local
PostgreSQL, a local broker or sync agent, local cache, local document storage,
device integration and local printing.

A site to site VPN or equivalent private connectivity joins the two. The
hospital continues to run when that link is down.

## Environments

Development runs on Docker Compose with mock integrations. Testing adds an
automated CI environment, an integration environment and a staging environment
with a device simulator. Production runs on Kubernetes in the cloud and on a
right sized container host on premises.

## Pipeline

Push, code quality, unit tests, security scanning, image build, integration
tests with Testcontainers, publish to the registry, deploy to staging, automated
tests, approval, production deploy with a rolling update, health checks and an
automatic rollback.

## Database changes

Flyway migrations only, forward only, and backward compatible for at least one
release so that a rolling deploy never meets a schema it cannot read. Expand,
migrate, contract. Never rename a column in a single release.

## Backup and recovery

Continuous archiving with point in time recovery for every PostgreSQL cluster,
nightly full backups with an off site copy, encrypted backups, and a restore
rehearsal every quarter with the result recorded. Recovery point objective
fifteen minutes, recovery time objective four hours for the central cloud and
one hour for a hospital node.
