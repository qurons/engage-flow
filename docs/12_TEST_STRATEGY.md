# Test Strategy and Quality Plan

**Version:** 0.1

## 1. Test pyramid

-   Unit tests: domain rules, state transitions, pricing and consent
    policy.
-   Component tests: module integration with test database.
-   Contract tests: SMS/Telegram adapter and webhook schemas.
-   Integration tests: PostgreSQL, Redis, broker and provider sandbox.
-   End-to-end tests: onboarding to campaign delivery.
-   Load tests: API, event ingestion, queue and provider throttling.
-   Security tests: tenant isolation, authorization, injection and
    secrets.
-   Recovery tests: outbox replay, DLQ replay, backup restore.

## 2. Required critical scenarios

1.  Tenant A cannot read or mutate Tenant B data.
2.  Repeated event with same idempotency key is processed once.
3.  Repeated provider webhook does not duplicate state or billing.
4.  Consent revoked after campaign creation but before dispatch is
    respected.
5.  Provider timeout does not create false delivered status.
6.  Non-retryable provider error is not retried indefinitely.
7.  Retryable errors use bounded backoff and jitter.
8.  DLQ item can be inspected and safely replayed.
9.  API key revocation blocks future requests.
10. Usage ledger reconciles with provider reports.

## 3. Test data

-   Synthetic customer identities and phone numbers.
-   No real customer data in local or shared test environments.
-   Provider sandbox credentials only.
-   Deterministic clock and idempotency fixtures.
-   Multiple tenants in every isolation suite.

## 4. Definition of Done

A story is done when: - Acceptance criteria pass. - Unit and integration
tests pass. - API/schema changes are documented. - Migrations are
reversible or have a documented forward recovery. - Logs and metrics are
added. - Security and tenant scope are reviewed. - No secrets or
personal data are leaked. - Reviewer approval is recorded.

## 5. Release gates

-   CI green.
-   No critical/high security findings.
-   Contract tests pass.
-   Load test meets agreed SLO.
-   Backup restore tested.
-   Rollback/forward-fix plan documented.
-   Staging UAT signed off.
