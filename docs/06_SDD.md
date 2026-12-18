# Software Design Document (SDD)

**Version:** 0.1 \| **Status:** Draft baseline

## 1. Design goals

-   Modular codebase suitable for a 2--4 developer team.
-   Strong domain boundaries.
-   Reliable asynchronous delivery.
-   Provider portability.
-   Tenant isolation and auditability.
-   Incremental extraction into services only when justified.

## 2. Architecture style

Start with a **modular monolith** plus independently scalable worker
processes. Use asynchronous messaging for durable background work. Do
not start with many microservices.

## 3. Modules

  Module             Responsibility
  ------------------ -------------------------------------------------
  identity           Users, sessions, authentication integration
  tenancy            Organizations, memberships, tenant context
  access             Roles, permissions, API key scopes
  customer           Customer profile, identifiers, attributes, tags
  consent            Consent evidence, suppression and preferences
  event              Event schema, ingestion and deduplication
  template           Template versions, localization and rendering
  audience           Segment definitions and audience snapshots
  campaign           Campaign lifecycle, schedule and approvals
  messaging          Message records, state machine and dispatch
  channel-sms        SMS provider adapters
  channel-telegram   Telegram Bot API adapter
  webhook            Signed outbound webhooks and retries
  billing            Plans, usage ledger, invoices
  analytics          Aggregated metrics and reporting
  audit              Append-only audit events

## 4. Dependency rules

-   Domain modules must not depend on web framework types.
-   Channel adapters implement application-defined interfaces.
-   Messaging orchestrates adapters; adapters do not own campaign logic.
-   Billing consumes immutable usage events; it must not infer usage
    from mutable message rows.
-   Analytics consumes events/read models and must not block delivery.
-   AI services cannot bypass consent, authorization, billing or
    dispatch policy.

## 5. Core interfaces

``` java
public interface ChannelProvider {
    Channel channel();
    ProviderSubmission submit(OutboundMessage message);
    ProviderReceipt parseReceipt(ProviderWebhookRequest request);
}

public interface ConsentPolicy {
    PolicyDecision evaluate(
        TenantId tenantId,
        CustomerId customerId,
        Channel channel,
        MessagePurpose purpose
    );
}

public interface MessageDispatcher {
    DispatchResult dispatch(MessageId messageId);
}
```

Interfaces are illustrative; exact types and exception contracts must be
finalized in implementation.

## 6. Reliability patterns

-   Transactional outbox for DB-to-broker publishing.
-   Idempotent event consumers.
-   Retry with exponential backoff and jitter.
-   Dead-letter queue with controlled replay.
-   Circuit breaker and provider health checks.
-   Provider-specific rate limiter.
-   Per-tenant quotas and fairness controls.
-   Reconciliation job for uncertain provider outcomes.
-   Immutable usage ledger.

## 7. Message processing sequence

1.  API validates authentication, tenant and request schema.
2.  Application checks idempotency key.
3.  Consent and suppression policy is evaluated.
4.  Message and outbox record are committed in one DB transaction.
5.  Outbox publisher sends event to broker.
6.  Worker loads message and selects configured provider.
7.  Adapter submits request.
8.  Provider response is stored.
9.  Receipt webhook updates delivery state idempotently.
10. Usage ledger records the billable event according to the contract.

## 8. Suggested repository layout

``` text
engageflow/
  apps/
    api/
    worker/
    dashboard/
  modules/
    identity/
    tenancy/
    customer/
    consent/
    event/
    template/
    audience/
    campaign/
    messaging/
    channel-sms/
    channel-telegram/
    webhook/
    billing/
    analytics/
    audit/
  contracts/
    openapi/
    events/
  infra/
    docker/
    migrations/
    observability/
  docs/
  scripts/
```

## 9. Error handling

Use typed domain/application errors. Map to stable API error codes at
the REST boundary. Never expose provider credentials, raw secrets or
sensitive provider payloads in client errors/logs.

## 10. Extraction criteria

Extract a module into a service only when one or more are true: -
Independent scaling requirement is measured. - Different availability or
security boundary is required. - Deployment cadence is materially
different. - Team ownership and operational capability exist. - Network
and distributed failure costs are justified.

Likely first candidates later: delivery workers, analytics ingestion and
AI orchestration.
