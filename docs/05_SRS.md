# Software Requirements Specification (SRS)

**Version:** 0.1 \| **Status:** Draft baseline

## 1. Purpose

Define observable system behavior and measurable quality requirements
for EngageFlow MVP.

## 2. Actors

-   Platform administrator.
-   Organization owner/admin.
-   Developer.
-   Marketer.
-   Analyst.
-   External SMS provider.
-   Telegram Bot API.
-   External business application.

## 3. Functional requirements

### Identity and tenancy

-   **FR-001:** Users can register/sign in using the configured identity
    flow.
-   **FR-002:** An organization owner can create an organization.
-   **FR-003:** An owner/admin can invite members and assign roles.
-   **FR-004:** Every business data query and mutation is tenant-scoped.
-   **FR-005:** API keys support scopes, expiry and revocation.

### Customer and consent

-   **FR-010:** Create/update customer using tenant-scoped external ID.
-   **FR-011:** Store normalized phone number and optional channel
    identifiers.
-   **FR-012:** Store customer attributes and tags.
-   **FR-013:** Store consent purpose, channel, source, timestamp and
    evidence reference.
-   **FR-014:** Apply suppression and opt-out rules before marketing
    dispatch.
-   **FR-015:** Record consent changes as append-only history.

### Events

-   **FR-020:** Accept validated events through authenticated API.
-   **FR-021:** Require tenant-scoped idempotency/event identifier.
-   **FR-022:** Preserve occurred_at and received_at separately.
-   **FR-023:** Publish accepted events through transactional outbox.
-   **FR-024:** Reject invalid payloads with structured errors.

### Templates and campaigns

-   **FR-030:** Create, update, version and archive templates.
-   **FR-031:** Support locale and safe variable interpolation.
-   **FR-032:** Create draft campaigns with channel, audience and
    template.
-   **FR-033:** Preview recipient count, sample rendering and estimated
    cost.
-   **FR-034:** Require authorized role and policy checks before launch.
-   **FR-035:** Persist audience snapshot or immutable audience
    definition/version.

### Messaging

-   **FR-040:** Create unique message records before dispatch.
-   **FR-041:** Dispatch through channel adapter.
-   **FR-042:** Persist provider message identifier and provider
    response.
-   **FR-043:** Ingest delivery receipts where supported.
-   **FR-044:** Distinguish queued, processing, accepted, delivered,
    failed and unknown states.
-   **FR-045:** Retry only classified retryable failures.
-   **FR-046:** Prevent duplicate dispatch through idempotency and
    provider-aware safeguards.

### Usage and billing

-   **FR-050:** Record immutable usage ledger entries.
-   **FR-051:** Apply plan limits and overage rules.
-   **FR-052:** Separate provider cost, platform fee, tax and credit.
-   **FR-053:** Provide organization usage view and invoice history.

### Developer platform

-   **FR-060:** Provide versioned REST API.
-   **FR-061:** Provide signed webhooks with retry and delivery history.
-   **FR-062:** Provide API key scopes and last-used metadata.
-   **FR-063:** Provide OpenAPI specification and quickstart.

### Audit

-   **FR-070:** Record security-sensitive and administrative actions.
-   **FR-071:** Audit records are append-only to application roles.
-   **FR-072:** Provide export for authorized organization admins.

## 4. Message state model

`CREATED -> VALIDATED -> POLICY_APPROVED -> QUEUED -> PROCESSING -> ACCEPTED_BY_PROVIDER -> DELIVERED`

Alternative terminal/intermediate states: - `REJECTED_POLICY` -
`FAILED_PERMANENT` - `RETRY_SCHEDULED` - `DELIVERY_UNKNOWN` -
`EXPIRED` - `CANCELLED`

`ACCEPTED_BY_PROVIDER` must never be represented as `DELIVERED`. Channel
adapters define which delivery events are available.

## 5. Non-functional requirements

-   **NFR-001 Availability:** MVP target 99.5% monthly for public API,
    excluding documented maintenance and external provider outages.
-   **NFR-002 Latency:** Read API p95 \< 300 ms under agreed benchmark
    load, excluding external provider calls.
-   **NFR-003 Ingestion:** Event acceptance p95 \< 500 ms under agreed
    benchmark load.
-   **NFR-004 Durability:** No acknowledged event/message may be
    silently lost.
-   **NFR-005 Isolation:** Tenant boundary enforced at service and
    database layers.
-   **NFR-006 Security:** TLS in transit; encryption at rest; secrets
    managed outside source code.
-   **NFR-007 Observability:** Correlation ID across API, outbox,
    broker, worker and provider adapter.
-   **NFR-008 Recovery:** Documented RPO/RTO, backup restore test before
    production.
-   **NFR-009 Localization:** Uzbek and Russian UI; English-ready
    message/template model.
-   **NFR-010 Accessibility:** Keyboard-operable core dashboard flows.

## 6. Error contract

Errors use stable machine-readable codes: - `VALIDATION_ERROR` -
`AUTHENTICATION_REQUIRED` - `PERMISSION_DENIED` - `TENANT_NOT_FOUND` -
`RESOURCE_NOT_FOUND` - `IDEMPOTENCY_CONFLICT` - `RATE_LIMITED` -
`CONSENT_REQUIRED` - `PROVIDER_UNAVAILABLE` - `QUOTA_EXCEEDED` -
`INTERNAL_ERROR`

## 7. Acceptance test examples

-   A user from Tenant A cannot retrieve Tenant B customer by guessed
    UUID.
-   Replaying the same event idempotency key does not create a second
    business event.
-   A marketing recipient with revoked consent is suppressed at dispatch
    time.
-   A provider timeout creates an unknown/reconciliation state rather
    than falsely reporting delivered.
-   A provider webhook replay does not duplicate delivery or billing
    events.
-   Revoked API key is rejected immediately or within documented cache
    invalidation window.
