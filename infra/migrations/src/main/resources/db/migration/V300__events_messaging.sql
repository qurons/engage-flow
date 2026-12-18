-- Step 3: event ingestion, outbox processing, messages, provider attempts and receipts.
-- (docs/05_SRS.md sections 3-4, docs/06_SDD.md sections 6-7, docs/09_DATABASE_DESIGN.md.)
-- Reuses events, idempotency_records and outbox_events from V1.

-- ---------------------------------------------------------------------------
-- Events: keep the client's customer reference even when no customer matches yet.
-- ---------------------------------------------------------------------------
ALTER TABLE events ADD COLUMN external_customer_id TEXT;
ALTER TABLE events ADD COLUMN request_id TEXT;
ALTER TABLE events ADD CONSTRAINT uq_events_tenant_id UNIQUE (tenant_id, id);

-- ---------------------------------------------------------------------------
-- Outbox: dead-letter rows that keep failing (controlled replay = clear dead_lettered_at).
-- ---------------------------------------------------------------------------
ALTER TABLE outbox_events ADD COLUMN dead_lettered_at TIMESTAMPTZ;
DROP INDEX idx_outbox_unpublished;
CREATE INDEX idx_outbox_pending ON outbox_events (available_at, created_at)
    WHERE published_at IS NULL AND dead_lettered_at IS NULL;

-- ---------------------------------------------------------------------------
-- Provider accounts: which provider a tenant uses per channel. Secrets are never stored
-- here; secret_ref names an entry in the secret manager / environment (NFR-006).
-- tenant_id NULL = platform-wide default account for that channel.
-- ---------------------------------------------------------------------------
CREATE TABLE provider_accounts (
    id         UUID PRIMARY KEY,
    tenant_id  UUID REFERENCES organizations (id),
    channel    TEXT        NOT NULL CHECK (channel IN ('sms', 'telegram')),
    provider   TEXT        NOT NULL CHECK (provider ~ '^[a-z][a-z0-9_]{1,31}$'),
    secret_ref TEXT,
    config     JSONB       NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(config) = 'object'),
    status     TEXT        NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'disabled')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
-- At most one active account per (tenant, channel), and one platform default per channel.
CREATE UNIQUE INDEX uq_provider_accounts_active ON provider_accounts (tenant_id, channel)
    WHERE status = 'active' AND tenant_id IS NOT NULL;
CREATE UNIQUE INDEX uq_provider_accounts_default ON provider_accounts (channel)
    WHERE status = 'active' AND tenant_id IS NULL;

-- ---------------------------------------------------------------------------
-- Messages (FR-040..046). One row per intended delivery; status follows the SRS state model.
-- campaign_id has no FK here: campaigns live in a later migration, which may add it.
-- ---------------------------------------------------------------------------
CREATE TABLE messages (
    id                  UUID PRIMARY KEY,
    tenant_id           UUID        NOT NULL REFERENCES organizations (id),
    customer_id         UUID        NOT NULL,
    campaign_id         UUID,
    event_id            UUID,
    channel             TEXT        NOT NULL CHECK (channel IN ('sms', 'telegram')),
    purpose             TEXT        NOT NULL CHECK (purpose IN ('marketing', 'transactional')),
    status              TEXT        NOT NULL CHECK (status IN (
                            'CREATED', 'VALIDATED', 'POLICY_APPROVED', 'QUEUED', 'PROCESSING',
                            'ACCEPTED_BY_PROVIDER', 'DELIVERED', 'REJECTED_POLICY', 'FAILED_PERMANENT',
                            'RETRY_SCHEDULED', 'DELIVERY_UNKNOWN', 'EXPIRED', 'CANCELLED')),
    status_reason       TEXT,
    idempotency_key     TEXT        NOT NULL CHECK (length(idempotency_key) BETWEEN 1 AND 255),
    recipient           TEXT        NOT NULL,   -- E.164 phone or Telegram chat id, snapshotted at creation
    body                TEXT        NOT NULL CHECK (length(body) BETWEEN 1 AND 4096),
    provider_account_id UUID REFERENCES provider_accounts (id),
    provider            TEXT,
    provider_message_id TEXT,
    attempt_count       INT         NOT NULL DEFAULT 0,
    next_attempt_at     TIMESTAMPTZ,
    processing_started_at TIMESTAMPTZ,
    expires_at          TIMESTAMPTZ,
    accepted_at         TIMESTAMPTZ,
    delivered_at        TIMESTAMPTZ,
    final_at            TIMESTAMPTZ,
    correlation_id      TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_messages_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_messages_idempotency UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT fk_messages_customer FOREIGN KEY (tenant_id, customer_id) REFERENCES customers (tenant_id, id),
    CONSTRAINT fk_messages_event FOREIGN KEY (tenant_id, event_id) REFERENCES events (tenant_id, id)
);
CREATE INDEX idx_messages_status ON messages (tenant_id, status, created_at);
CREATE INDEX idx_messages_campaign ON messages (tenant_id, campaign_id) WHERE campaign_id IS NOT NULL;
CREATE INDEX idx_messages_dispatch ON messages (next_attempt_at)
    WHERE status IN ('QUEUED', 'RETRY_SCHEDULED');
CREATE INDEX idx_messages_processing ON messages (processing_started_at) WHERE status = 'PROCESSING';
CREATE INDEX idx_messages_awaiting_receipt ON messages (accepted_at) WHERE status = 'ACCEPTED_BY_PROVIDER';

-- Append-only status history: every transition with its reason.
CREATE TABLE message_status_history (
    id          UUID PRIMARY KEY,
    tenant_id   UUID        NOT NULL,
    message_id  UUID        NOT NULL,
    from_status TEXT,
    to_status   TEXT        NOT NULL,
    reason      TEXT,
    occurred_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_history_message FOREIGN KEY (tenant_id, message_id) REFERENCES messages (tenant_id, id)
);
CREATE INDEX idx_history_message ON message_status_history (tenant_id, message_id, occurred_at);
CREATE TRIGGER trg_message_history_append_only
    BEFORE UPDATE OR DELETE ON message_status_history
    FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- One row per provider submission attempt (FR-042).
CREATE TABLE message_attempts (
    id                  UUID PRIMARY KEY,
    tenant_id           UUID        NOT NULL,
    message_id          UUID        NOT NULL,
    attempt_no          INT         NOT NULL CHECK (attempt_no >= 1),
    provider_account_id UUID REFERENCES provider_accounts (id),
    provider            TEXT        NOT NULL,
    provider_message_id TEXT,
    outcome             TEXT        NOT NULL CHECK (outcome IN (
                            'in_flight', 'accepted', 'retryable_failure', 'permanent_failure', 'unknown')),
    error_code          TEXT,
    error_detail        TEXT,                    -- sanitized; never credentials or raw payloads
    started_at          TIMESTAMPTZ NOT NULL,
    finished_at         TIMESTAMPTZ,
    CONSTRAINT fk_attempts_message FOREIGN KEY (tenant_id, message_id) REFERENCES messages (tenant_id, id),
    CONSTRAINT uq_attempts_no UNIQUE (message_id, attempt_no)
);
-- Receipts are matched by the provider's id (docs/09 section 4).
CREATE UNIQUE INDEX uq_attempts_provider_message ON message_attempts (provider, provider_message_id)
    WHERE provider_message_id IS NOT NULL;

-- Delivery receipts as received (FR-043). receipt_key dedups webhook replays.
CREATE TABLE provider_receipts (
    id                  UUID PRIMARY KEY,
    provider            TEXT        NOT NULL,
    receipt_key         TEXT        NOT NULL,
    provider_message_id TEXT        NOT NULL,
    status              TEXT        NOT NULL CHECK (status IN ('delivered', 'failed', 'expired', 'unknown')),
    error_code          TEXT,
    occurred_at         TIMESTAMPTZ,
    tenant_id           UUID,
    message_id          UUID,
    outcome             TEXT        NOT NULL DEFAULT 'pending' CHECK (outcome IN ('pending', 'applied', 'ignored', 'unmatched')),
    received_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at        TIMESTAMPTZ,
    CONSTRAINT uq_receipts_key UNIQUE (provider, receipt_key)
);
CREATE INDEX idx_receipts_unmatched ON provider_receipts (received_at) WHERE outcome = 'unmatched';
