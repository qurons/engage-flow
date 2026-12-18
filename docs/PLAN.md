# Implementation plan

Derived from `14_DEVELOPMENT_ROADMAP.md`, `05_SRS.md` and the ADRs. Each step ends with its
exit-gate tests green in CI.

## Step 1 — Foundation  ✅
- Maven multi-module repo (api, worker, shared-kernel, migrations), Spring Boot 4.2 / Java 21.
- Flyway V1: organizations, users, memberships, api_keys, customers (+identifiers, tags),
  consent_records, suppressions, events, idempotency_records, outbox_events, audit_logs.
- Error envelope + stable codes, request id correlation, health probes.
- docker compose (Postgres, Redis), Dockerfile, GitHub Actions CI.
- Exit gate: schema guarantees tested (tenant-consistent FKs, dedup keys, append-only tables).

## Step 2 — Core platform (roadmap phase 1)  ✅ (PR feature/core-platform)
- Dashboard sign-in via OIDC JWT (provider TBD), organizations, invites, roles.
- Permission matrix enforced in services (not only UI); tenant context from principal/API key.
- API keys: create (shown once), SHA-256 hash, scopes, expiry, revoke, last-used.
- Customers API (`POST/GET/PATCH /v1/customers`), consent API (append-only), suppression.
- Audit log writes for security-sensitive actions; paginated `GET /v1/audit-logs`.
- Exit gate: cross-tenant negative tests for every resource; revoked key rejected.

## Step 3 — Events and messaging core (roadmap phase 2)
- `POST /v1/events` with Idempotency-Key, 202 after durable acceptance, occurred/received times.
- Transactional outbox + worker publisher (DB queue first; broker per ADR when volume justifies).
- Message state machine (SRS section 4), attempts, retry classification with backoff + jitter, DLQ.
- `ChannelProvider` adapters: SMS (first provider TBD, sandbox/mock until contract) and Telegram Bot API.
- Receipt webhooks, idempotent state updates, `DELIVERY_UNKNOWN` on timeouts.
- Exit gate: duplicate event/send, webhook replay and provider-timeout scenarios pass.

## Step 4 — Campaigns, billing, dashboard (roadmap phase 3)
- Templates with versions, locales and safe interpolation.
- Segments, campaign draft → preview (count, sample, cost) → approval/launch with audience snapshot.
- Consent re-check at dispatch, tenant quotas and rate limits.
- Usage ledger (immutable), plans/limits, usage view; signed outbound webhooks with retries.
- React + TS dashboard: Overview, Customers, Campaigns, Templates, Channels, Developers, Billing.
- Exit gate: end-to-end pilot workflow and billing reconciliation.

### Step 4 backend: what is built (migrations V400–V403, `modules/platform` packages
`template`, `audience`, `campaign`, `billing`, `webhook`)
- Templates: immutable versions, locale map with fallback, logic-free `{{ attributes.x | default: "…" }}`
  placeholders (`customer.*`, `attributes.*` only), SMS segment counting (GSM-7 / UCS-2).
- Segments: JSON rule tree (`all`/`any`, attributes, tags, locale, created_at, events within N days)
  compiled to parameterized SQL; nothing user-supplied reaches SQL text.
- Campaigns: draft → preview (matched / no address / suppressed / no consent / recipients, masked samples,
  cost estimate, quota check) → launch with `Idempotency-Key` (immutable audience snapshot in
  `campaign_audiences` + `campaign_recipients`, template version pinned, quota checked under a lock) →
  `campaign.launched` outbox event. Scheduled campaigns can be cancelled (`campaign.cancelled` event).
  Launch needs `CAMPAIGNS_LAUNCH` (owner, admin, marketer; never an API key).
- Billing: `pilot` plan (placeholder prices), lazily created monthly subscription, append-only
  `usage_ledger` split into provider_cost / platform_fee / credit, idempotent per source reference,
  `messages_per_month` (billed + reserved by launched audiences) and `recipients_per_campaign` limits.
- Webhooks: endpoints with event filters, AES-GCM encrypted secrets, Standard Webhooks signatures
  (`webhook-id`, `webhook-timestamp`, `webhook-signature`), rotation with 24h overlap, SSRF guard,
  SKIP LOCKED dispatcher in the worker with backoff + jitter (10 attempts), attempt history, replay.

### Contract for messaging (step 3)
- Consume outbox `campaign.launched` (`execution_id`, `template_version_id`, `dispatch_at`, …); page
  recipients with `CampaignService.recipients(...)`; render with `TemplateService.versionById` +
  `Template.Version.bodyFor(locale)` + `TemplateText`; re-check `ConsentService.evaluate` per message.
- Skip executions whose campaign is `cancelled`; set the campaign `completed` when all messages are final.
- Bill each accepted message once: `BillingService.record(tenant, new Usage("sms.segment", segments,
  <message id>, campaignId, acceptedAt))`.
- Emit customer webhooks with `WebhookService.publish(tenant, "message.delivered" | …, data)`.
- Not built yet: approval workflow (launch is the authorization step), Redis rate limits, invoices.

## Open questions (from TZ section 9)
First SMS provider and sender ID rules, Telegram bot onboarding model, payment provider,
hosting region and data residency. Adapters stay provider-agnostic until these are decided.
