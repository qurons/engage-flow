# Development Roadmap

**Version:** 0.1 \| **Planning assumption:** 2--4 developers

Dates are indicative. Re-estimate after discovery, provider onboarding
and technical spikes.

## Phase 0 --- Discovery and foundation (2--3 weeks)

Deliverables: - 20 customer interviews planned/completed. - Beachhead
segment selected. - SMS provider due diligence. - Telegram Bot API proof
of concept. - Architecture decisions approved. - UX prototype. -
Repository, CI and environments.

Exit gate: at least 3 credible pilot candidates and a validated first
use case.

## Phase 1 --- Core platform (4--6 weeks)

Deliverables: - Identity, tenant and RBAC. - Customer and consent
model. - API key management. - PostgreSQL migrations. - Audit logs. -
Dashboard shell. - Basic API documentation.

Exit gate: tenant isolation tests pass.

## Phase 2 --- Event and messaging core (4--6 weeks)

Deliverables: - Event ingestion. - Idempotency. - Transactional
outbox. - Worker and queue. - SMS adapter. - Telegram adapter. - Message
lifecycle. - Provider webhook handling.

Exit gate: duplicate/retry/provider-timeout scenarios pass.

## Phase 3 --- Campaign and billing MVP (4--6 weeks)

Deliverables: - Template engine. - Basic segments. - Campaign
create/preview/launch. - Usage ledger. - Plan limits. - Delivery
dashboard. - Webhooks.

Exit gate: end-to-end pilot workflow and billing reconciliation pass.

## Phase 4 --- Pilot and hardening (3--4 weeks)

Deliverables: - 3--5 pilot organizations. - Monitoring and runbooks. -
Load and security tests. - Onboarding and support materials. - Pricing
validation. - Product feedback and fixes.

Exit gate: pilot success criteria met and paid conversion evidence.

## Phase 5 --- Automation (6--10 weeks)

-   Visual Journey Builder.
-   Event/time triggers.
-   Conditional branches.
-   Workflow versioning.
-   Execution history and replay.
-   Mobile push integration.

## Phase 6 --- Intelligence (ongoing)

-   AI template assistant.
-   Campaign copilot.
-   Journey draft generation.
-   Smart routing recommendations.
-   A/B testing.
-   Revenue attribution.
-   Human approval and evaluation gates.

## Suggested small-team allocation

For 2--4 developers: - Developer A: backend/domain, tenancy, customer,
events. - Developer B: messaging, provider adapters, reliability. -
Developer C: frontend/dashboard and developer portal. - Developer D (if
available): QA/DevOps, integrations, analytics and security.

With only two developers, combine roles and reduce scope; do not
parallelize all modules.

## Roadmap governance

Every phase has: - Owner. - Scope and exclusions. - Acceptance
criteria. - Dependencies. - Risk register. - Demo. - Release decision.
