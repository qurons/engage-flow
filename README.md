# EngageFlow

Multi-tenant customer engagement platform (customer profiles, events, SMS/Telegram messaging,
campaigns, usage billing). Uzbekistan-first. Product and engineering specs live in [`docs/`](docs/README.md);
the implementation plan is [`docs/PLAN.md`](docs/PLAN.md).

## Stack

- Java 21, Spring Boot 4.2, Maven multi-module (modular monolith + worker, ADR-001)
- PostgreSQL 16 with Flyway migrations (ADR-002); Redis for cache/rate limits
- React + TypeScript dashboard in [`dashboard/`](dashboard/README.md) (Vite, mock API until the backend endpoints land)

## Layout

```text
apps/api              REST API (/v1), owns database migrations at startup
apps/worker           background workers (outbox publisher, dispatch, receipts)
modules/shared-kernel framework-free primitives: ids, error codes, tenant id
infra/migrations      Flyway SQL (classpath:db/migration)
infra/docker          compose stack and app Dockerfile
dashboard/            React + TypeScript web dashboard
docs/                 specs (01-18) and implementation plan
```

## Local setup

```bash
# 1. Start PostgreSQL + Redis (creates engageflow and engageflow_test databases)
docker compose -f infra/docker/compose.yaml up -d

# 2. Build and run all tests (unit + integration; integration tests use engageflow_test)
mvn verify

# 3. Run the API on :8080 (applies migrations)
mvn -pl apps/api -am spring-boot:run
curl -i localhost:8080/actuator/health
```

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
