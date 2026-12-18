# Database Design

**Version:** 0.1 \| **Database:** PostgreSQL

## 1. Design principles

-   Every tenant-owned row has `tenant_id`.
-   Use UUID/ULID public identifiers; internal numeric IDs may be used
    where appropriate.
-   Enforce tenant scope in application queries and PostgreSQL Row-Level
    Security where operationally appropriate.
-   Use foreign keys and unique constraints.
-   Store money as integer minor units or exact decimal with explicit
    currency; never floating point.
-   Store timestamps in UTC (`timestamptz`).
-   Keep consent history and billing ledger append-only.
-   Avoid putting unbounded event/message history in customer JSON
    blobs.

## 2. Core entities

  -----------------------------------------------------------------------
  Table                               Key fields
  ----------------------------------- -----------------------------------
  organizations                       id, name, slug, status,
                                      country_code

  users                               id, email, display_name, status

  memberships                         tenant_id, user_id, role

  api_keys                            id, tenant_id, key_hash, scopes,
                                      expires_at, revoked_at

  customers                           id, tenant_id, external_id,
                                      phone_e164, locale

  customer_identifiers                id, tenant_id, customer_id, type,
                                      value_hash/encrypted_value

  customer_attributes                 tenant_id, customer_id, attributes
                                      JSONB

  customer_tags                       tenant_id, customer_id, tag

  consent_records                     id, tenant_id, customer_id,
                                      channel, purpose, status, source,
                                      recorded_at

  events                              id, tenant_id, event_key,
                                      event_name, customer_id,
                                      occurred_at, properties

  templates                           id, tenant_id, name, channel,
                                      locale

  template_versions                   id, template_id, version, content,
                                      created_at

  segments                            id, tenant_id, name, definition
                                      JSONB

  campaigns                           id, tenant_id, name, channel,
                                      status, scheduled_at

  campaign_audiences                  id, campaign_id, snapshot_ref,
                                      recipient_count

  messages                            id, tenant_id, campaign_id,
                                      customer_id, channel, status

  message_attempts                    id, message_id, provider_id,
                                      provider_message_id, status,
                                      error_code

  provider_accounts                   id, tenant_id, channel, provider,
                                      encrypted_credentials, status

  webhook_endpoints                   id, tenant_id, url, secret_ref,
                                      status

  webhook_deliveries                  id, endpoint_id, event_id, attempt,
                                      status

  usage_ledger                        id, tenant_id, usage_type,
                                      quantity, unit, amount_minor,
                                      currency

  plans                               id, code, limits JSONB

  subscriptions                       id, tenant_id, plan_id, status,
                                      period_start, period_end

  invoices                            id, tenant_id, number, currency,
                                      total_minor, status

  audit_logs                          id, tenant_id, actor_id, action,
                                      target_type, target_id, created_at

  outbox_events                       id, tenant_id, aggregate_type,
                                      aggregate_id, event_type, payload,
                                      published_at
  -----------------------------------------------------------------------

## 3. Relationship overview

``` text
organizations 1---N memberships N---1 users
organizations 1---N customers
customers 1---N customer_identifiers
customers 1---N consent_records
customers 1---N events
organizations 1---N campaigns
campaigns 1---N messages
messages 1---N message_attempts
organizations 1---N provider_accounts
organizations 1---N usage_ledger
organizations 1---N audit_logs
```

## 4. Important constraints

-   `UNIQUE(tenant_id, external_id)` on customers where external_id is
    present.
-   `UNIQUE(tenant_id, event_key)` on deduplicated event identity.
-   `UNIQUE(tenant_id, idempotency_key, operation_scope)` in idempotency
    records.
-   `UNIQUE(tenant_id, user_id)` on memberships.
-   Foreign keys must include tenant-consistency strategy; do not rely
    on UUID secrecy.
-   Provider message IDs may need
    `(provider_account_id, provider_message_id)` uniqueness.

## 5. Indexing

Initial indexes: - customers `(tenant_id, external_id)`. - customers
`(tenant_id, phone_e164)` where permitted. - events
`(tenant_id, event_name, occurred_at DESC)`. - events
`(tenant_id, customer_id, occurred_at DESC)`. - campaigns
`(tenant_id, status, created_at DESC)`. - messages
`(tenant_id, status, created_at)`. - messages
`(tenant_id, campaign_id)`. - message_attempts
`(provider_account_id, provider_message_id)`. - usage_ledger
`(tenant_id, created_at DESC)`. - outbox_events
`(published_at, created_at)` for unpublished scan. - audit_logs
`(tenant_id, created_at DESC)`.

Validate indexes using actual query plans and production-like data.

## 6. Retention and partitioning

-   Define retention per data class and contract.
-   Consider time partitioning for high-volume events, messages and
    audit data after measuring volume.
-   Archive or aggregate analytics data where appropriate.
-   Support deletion/anonymization requests while preserving legally
    required financial/audit records according to reviewed policy.
-   Never silently delete records required for billing reconciliation.

## 7. Example DDL

``` sql
CREATE TABLE customers (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES organizations(id),
    external_id TEXT,
    phone_e164 TEXT,
    locale VARCHAR(12),
    attributes JSONB NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_customer_external UNIQUE (tenant_id, external_id)
);

CREATE INDEX idx_customers_tenant_phone
    ON customers (tenant_id, phone_e164);

CREATE TABLE usage_ledger (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES organizations(id),
    usage_type TEXT NOT NULL,
    quantity BIGINT NOT NULL CHECK (quantity >= 0),
    unit TEXT NOT NULL,
    amount_minor BIGINT NOT NULL,
    currency CHAR(3) NOT NULL,
    source_reference TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, source_reference, usage_type)
);
```

This is illustrative baseline DDL. Final migrations must include
tenant-consistent foreign keys, RLS policy design, encryption strategy
and all required constraints.
