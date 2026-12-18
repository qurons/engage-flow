# Architecture Decision Records (ADR)

**Status:** Proposed decisions; approve before implementation.

## ADR-001: Start with modular monolith

**Decision:** Use a modular monolith with separate worker process(es),
not a large microservice fleet.

**Reason:** Small team, faster iteration, simpler deployment and
debugging.

**Consequences:** Enforce module boundaries and avoid shared-table
coupling. Extract services only with measured need.

## ADR-002: PostgreSQL as transactional source of truth

**Decision:** PostgreSQL stores tenant, customer, campaign, message,
consent, billing and outbox data.

**Reason:** Strong transactions, constraints and mature ecosystem.

**Consequences:** Plan indexes, partitioning and retention based on
observed workload.

## ADR-003: Transactional outbox for asynchronous processing

**Decision:** Persist business changes and outbox records in one
transaction; publish asynchronously.

**Reason:** Avoid dual-write message loss.

**Consequences:** Outbox publisher, retries, monitoring and cleanup are
required.

## ADR-004: Provider adapter abstraction

**Decision:** All channel providers implement internal channel
contracts.

**Reason:** Provider portability and controlled failover.

**Consequences:** Contract tests and provider-specific capability
metadata are required.

## ADR-005: Consent enforcement is deterministic

**Decision:** Consent/suppression is checked by application policy
services immediately before dispatch. AI cannot override it.

**Reason:** Safety, trust and compliance.

**Consequences:** Consent records and policy tests are critical path.

## ADR-006: AI is advisory before it is autonomous

**Decision:** AI creates drafts and recommendations; consequential
actions require user approval.

**Reason:** Prevent hallucinations, prompt injection and unintended
customer communication.

**Consequences:** Approval workflow, structured outputs and audit logs
are required.

## ADR-007: Defer Kubernetes

**Decision:** Use a simpler repeatable container deployment initially;
adopt Kubernetes only when justified.

**Reason:** Operational overhead is significant for a small team.

**Consequences:** Deployment abstraction and infrastructure-as-code
should keep migration possible.

## ADR template

-   ID and title
-   Status: Proposed / Accepted / Superseded
-   Context
-   Decision
-   Alternatives
-   Consequences
-   Date and approver
