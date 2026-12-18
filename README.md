# EngageFlow

Multi-tenant customer engagement platform (customer profiles, events, SMS/Telegram messaging,
campaigns, usage billing). Uzbekistan-first. Product and engineering specs live in [`docs/`](docs/README.md);
the implementation plan is [`docs/PLAN.md`](docs/PLAN.md).

## Stack

- Java 21, Spring Boot 4.2, Maven multi-module (modular monolith + worker, ADR-001)
- PostgreSQL 16 with Flyway migrations (ADR-002); Redis for cache/rate limits
- React + TypeScript dashboard (later phase)

## Layout

```text
apps/api              REST API (/v1), owns database migrations at startup
apps/worker           background workers (outbox publisher, dispatch, receipts)
modules/shared-kernel framework-free primitives: ids, error codes, tenant id
modules/platform      business services, package per module (access, tenancy, identity,
                      apikey, customer, consent, audit); no web types
infra/migrations      Flyway SQL (classpath:db/migration)
infra/docker          compose stack and app Dockerfile
docs/                 specs (01-18) and implementation plan
```

## Local setup

```bash
# 1. Start PostgreSQL + Redis (creates engageflow and engageflow_test databases)
docker compose -f infra/docker/compose.yaml up -d

# 2. Build and run all tests (unit + integration; integration tests use engageflow_test)
mvn verify

# 3. Run the API on :8080 (applies migrations), trusting the local Keycloak for dashboard sign-in
ENGAGEFLOW_OIDC_ISSUER=http://localhost:8180/realms/engageflow \
ENGAGEFLOW_OIDC_AUDIENCE=engageflow-api \
mvn -pl apps/api -am spring-boot:run
curl -i localhost:8080/actuator/health
```

## Authentication

- **API keys** (server-to-server): `Authorization: Bearer ef_live_…`. The key fixes the tenant;
  scopes (`customers:read`, `customers:write`, `consent:write`, `events:write`) limit what it can do.
  Created in the dashboard, shown once, stored only as a SHA-256 hash, revocation is immediate.
- **Dashboard users**: OIDC access token (`Authorization: Bearer <jwt>`) from the provider set in
  `ENGAGEFLOW_OIDC_ISSUER` (optional `ENGAGEFLOW_OIDC_AUDIENCE`), plus `X-Organization-Id: org_…`
  for tenant-scoped calls. The header only selects one of the user's own organizations.
  Without an issuer the API runs in API-key-only mode.
- The chosen provider is **Keycloak, self-hosted** (keeps identity data on our own infrastructure).
  Locally, compose starts it on :8180 with realm `engageflow`, public PKCE client
  `engageflow-dashboard` (redirects to `http://localhost:5173`) and dev user
  `owner@example.test` / `dev-only-password`. Admin console: http://localhost:8180 (admin/admin).
  These credentials are for local development only.
- Roles: owner, admin, developer, marketer, analyst, read_only (matrix in
  `modules/platform/.../access/Role.java`). Controllers take a `TenantPrincipal` argument; services
  call `principal.require(Permission.X)` and scope every query by its tenant.

Worker / messaging settings: `ENGAGEFLOW_TELEGRAM_BOT_TOKEN` (platform bot),
`ENGAGEFLOW_DEFAULT_SMS_PROVIDER` (default `sandbox_sms`), `ENGAGEFLOW_SANDBOX_SMS_WEBHOOK_SECRET`
(API, verifies sandbox receipts), and `ENGAGEFLOW_SECRETS_<REF>` for secrets that
`provider_accounts.secret_ref` points to. Run the worker with `mvn -pl apps/worker -am spring-boot:run`.

Configuration is environment-driven: `ENGAGEFLOW_DB_URL`, `ENGAGEFLOW_DB_USER`,
`ENGAGEFLOW_DB_PASSWORD`, `ENGAGEFLOW_TEST_DB_URL`, `PORT`.

## Conventions already in place

- Responses use the `{data, meta}` / `{error, meta}` envelopes from `docs/08_API_SPECIFICATION.md`,
  with the stable error codes from `docs/05_SRS.md` section 6.
- Every request gets an `X-Request-Id` (echoed if the client sends a safe value) that is
  also in every log line.
- Public ids are prefixed, time-ordered and opaque, e.g. `cus_01ma57rce5f7cvsxc3j0g9az60`.
- Tenant-owned child tables use composite `(tenant_id, …)` foreign keys, so a row can never
  point at another tenant's data. Consent history and audit logs are append-only in the database.

See [`docs/17_CONTRIBUTING.md`](docs/17_CONTRIBUTING.md) for branch, commit and PR rules.
