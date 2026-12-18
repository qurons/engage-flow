# DevOps and Observability

**Version:** 0.1

## 1. Repository and branching

Recommended trunk-based workflow: - Short-lived feature branches. - Pull
request required. - Main branch protected. - CI required before merge. -
Release tags use semantic versioning.

## 2. CI pipeline

1.  Formatting and lint.
2.  Compile/build.
3.  Unit tests.
4.  Dependency and secret scan.
5.  SAST.
6.  Container build.
7.  Integration tests.
8.  Publish immutable artifact.
9.  Deploy to staging.
10. Smoke tests and approval.
11. Production deployment with rollback strategy.

## 3. Environments

Local, development, staging and production must use separate
credentials, databases and provider accounts.

## 4. Observability

Use OpenTelemetry traces, structured JSON logs and metrics.

Required metrics: - API request count, error rate and latency. - Event
acceptance/rejection. - Outbox backlog and publish lag. - Queue depth
and oldest message age. - Dispatch success/failure by provider. -
Delivery receipt lag. - Retry and DLQ counts. - Provider latency and
rate-limit responses. - Usage ledger volume and reconciliation
mismatch. - Tenant quota rejection. - Database connection pool and query
latency.

## 5. Correlation

Propagate: - `request_id` - `tenant_id` (non-sensitive internal
identifier) - `event_id` - `campaign_id` - `message_id` -
`provider_attempt_id` - `trace_id`

Do not log raw phone numbers, message bodies, API keys, bot tokens or
provider secrets by default.

## 6. Alerting

Initial alerts: - Public API availability degradation. - Queue age
exceeds agreed threshold. - Provider failure rate spike. - DLQ growth. -
Database saturation. - Outbox publishing stalled. - Billing
reconciliation mismatch. - Certificate/secret expiry.

Thresholds must be set after pilot baseline measurement.

## 7. Deployment

-   Immutable versioned images.
-   Database migration before compatible app rollout.
-   Health/readiness checks.
-   Graceful worker shutdown.
-   Canary or rolling deploy.
-   Documented rollback and forward-fix process.
