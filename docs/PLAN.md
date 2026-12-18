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

## Step 3 — Events and messaging core (roadmap phase 2)  ✅
- `POST /v1/events` with Idempotency-Key, 202 after durable acceptance, occurred/received times.
  Same key + same body replays the stored response (`Idempotent-Replayed: true`); same key +
  different body is `IDEMPOTENCY_CONFLICT`; a repeated client `event_id` is deduplicated.
- Transactional outbox (`OutboxWriter`, mandatory transaction) + worker `OutboxProcessor`
  (SKIP LOCKED, backoff, dead-letter + replay). DB queue first; broker per ADR when volume justifies.
- Message state machine (SRS section 4) in `MessageStatus`; every transition is a compare-and-set,
  appended to `message_status_history` and emitted as `message.status_changed`.
- Dispatch: claim (PROCESSING + attempt row) -> provider call outside any transaction -> record.
  Retry only RETRYABLE outcomes, exponential backoff with full jitter, max attempts; timeouts and
  crashed sends go to `DELIVERY_UNKNOWN`, never back to the queue. Consent re-checked at dispatch.
- `ChannelProvider` adapters: `sandbox_sms` (scripted outcomes until the SMS contract is chosen) and
  `telegram_bot` (Bot API sendMessage; delivery confirmed on submit).
- Receipt webhooks at `/webhooks/providers/{provider}` (adapter-verified signature), deduplicated per
  receipt, applied only when the state model allows; early receipts are matched later.
- `GET /v1/messages/{id}` (scope `messages:read`) with status history; recipient never returned.
- Exit gate: `MessagingFlowIT` (worker) and `EventsIT` (api) cover duplicate event/send, webhook
  replay, provider timeout, retry exhaustion, consent revoked at dispatch and worker crash.
- Campaign integration (step 4 contract): `campaign.launched` -> `CampaignDispatcher` creates messages in
  outbox batches (`campaign.dispatch_batch`, progress in `campaign_dispatches`, V301), rendered from the
  pinned template version, consent re-checked, scheduled campaigns wait for `dispatch_at`;
  `campaign.cancelled` cancels unsent messages. `MessageEffectsHandler` bills each accepted message once
  (`sms.segment` / `telegram.message`), publishes `message.accepted|delivered|failed` webhooks and moves the
  campaign scheduled -> running -> completed (completed = no message left in the send pipeline).
  `GET /v1/campaigns/{id}/messages` and `/v1/campaigns/{id}/stats`.
- Follow-ups: real SMS adapter once the provider is chosen, per-tenant/provider rate limits,
  reconciliation job for `DELIVERY_UNKNOWN`, Telegram 403 -> suppression, Telegram chat id storage
  (customer_identifiers has no writer yet, so Telegram campaign messages are rejected as recipient_missing).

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
