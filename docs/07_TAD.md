# Technical Architecture Document (TAD)

**Version:** 0.1 \| **Status:** Proposed architecture

## 1. Logical architecture

``` text
Business Apps / Dashboard / Developer Portal
                  |
             HTTPS / REST
                  |
          API Gateway / WAF
                  |
        EngageFlow Application
  +----------------------------------+
  | Identity / Tenant / Access       |
  | Customer / Consent / Event       |
  | Campaign / Audience / Template   |
  | Messaging / Billing / Audit      |
  +----------------------------------+
          |                 |
     PostgreSQL          Redis
          |
   Transactional Outbox
          |
      Event Broker
          |
      Worker Pool
       /       \
 SMS Adapter  Telegram Adapter
    |              |
 SMS Provider   Telegram Bot API
       \          /
        Receipt/Webhook Ingress

Analytics consumer -> Analytics store (later phase)
AI orchestration -> approved internal tools (later phase)
```

## 2. Deployment topology

MVP: - One API deployment with multiple replicas when needed. - One or
more worker deployments. - PostgreSQL managed or reliably operated. -
Redis for cache, rate limits and short-lived coordination. - Broker
selected by ADR; managed service preferred if operationally practical. -
Object storage for exports and retained artifacts. - Reverse proxy/WAF
and TLS termination. - Centralized logs, metrics and traces.

Avoid Kubernetes until team experience, deployment scale or isolation
requirements justify its operational burden. Docker Compose is suitable
for local development; production should use a repeatable deployment
platform.

## 3. Environment separation

-   `local`: developer machines.
-   `dev`: shared integration environment with test credentials.
-   `staging`: production-like UAT and load/security tests.
-   `production`: restricted access, real provider credentials and
    customer data.

No production data should be copied into dev/staging without approved
masking and controls.

## 4. Network zones

-   Public edge: WAF, API gateway, webhook ingress.
-   Private application network: API and workers.
-   Data subnet: database, cache, broker.
-   Egress controls: workers only to approved provider endpoints.
-   Admin access: SSO/MFA and audited privileged access.

## 5. Scaling model

Scale independently by: - API request rate. - Event ingestion
throughput. - Per-channel queue depth. - Provider throughput/rate
limits. - Webhook processing lag. - Analytics consumption.

Use per-tenant fairness and provider-level rate limits to prevent one
tenant from starving others.

## 6. Data architecture

-   PostgreSQL: transactional source of truth.
-   Redis: cache, rate limiting and ephemeral coordination; not the sole
    durable message store.
-   Kafka/managed broker: asynchronous event transport where volume and
    operations justify it.
-   ClickHouse: analytical events and aggregates after MVP.
-   Object storage: exports, backups and retained artifacts.

## 7. Regional expansion

Introduce country configuration: - Country and currency. - Provider
routing and sender identity. - Phone number normalization. - Locale and
timezone. - Consent policy profile. - Data retention and residency
configuration.

Do not assume one country's telecom, privacy or sender-ID rules apply to
another.

## 8. Availability and recovery

Initial targets: - API availability 99.5% monthly. - RPO and RTO to be
agreed before production; initial proposal RPO \<= 15 minutes and RTO
\<= 4 hours, subject to database/hosting capabilities. - Daily backup
plus point-in-time recovery where available. - Quarterly restore
exercise. - Broker replay and DLQ procedure tested.

## 9. Capacity planning

Do not invent capacity figures before pilot traffic is measured.
Benchmark: - Events/sec. - Messages queued/sec. - Provider
requests/sec. - Webhook receipts/sec. - DB write IOPS and connection
pool. - Queue lag under provider throttling.

Record workload shape, payload sizes, tenant mix and test environment
with every benchmark.
