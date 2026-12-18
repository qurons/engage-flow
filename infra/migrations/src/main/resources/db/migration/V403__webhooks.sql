-- Signed outbound webhooks with retries, delivery history and secret rotation (FR-061, API spec section 7).

CREATE TABLE webhook_endpoints (
    id          UUID PRIMARY KEY,
    tenant_id   UUID        NOT NULL REFERENCES organizations (id),
    url         TEXT        NOT NULL CHECK (length(url) BETWEEN 10 AND 2000),
    description TEXT,
    event_types TEXT[]      NOT NULL CHECK (cardinality(event_types) > 0),
    status      TEXT        NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'disabled')),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_webhook_endpoints_tenant_id UNIQUE (tenant_id, id)
);
CREATE INDEX idx_webhook_endpoints_tenant ON webhook_endpoints (tenant_id, id DESC);

-- Signing secrets, encrypted at rest (AES-GCM, key from configuration). During rotation the old
-- secret stays valid until expires_at and every delivery is signed with all live secrets.
CREATE TABLE webhook_secrets (
    id               UUID PRIMARY KEY,
    tenant_id        UUID        NOT NULL,
    endpoint_id      UUID        NOT NULL,
    encrypted_secret BYTEA       NOT NULL,
    expires_at       TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_webhook_secrets_endpoint FOREIGN KEY (tenant_id, endpoint_id) REFERENCES webhook_endpoints (tenant_id, id)
);
CREATE INDEX idx_webhook_secrets_endpoint ON webhook_secrets (endpoint_id, created_at DESC);

CREATE TABLE webhook_deliveries (
    id               UUID PRIMARY KEY,         -- also the webhook-id header; stable across retries
    tenant_id        UUID        NOT NULL,
    endpoint_id      UUID        NOT NULL,
    event_id         UUID        NOT NULL,     -- one logical event fans out to many endpoints
    event_type       TEXT        NOT NULL,
    payload          JSONB       NOT NULL,
    status           TEXT        NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'succeeded', 'failed')),
    attempts         INT         NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_status_code INT,
    last_error       TEXT,
    delivered_at     TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_webhook_deliveries_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_webhook_deliveries_event UNIQUE (endpoint_id, event_id),
    CONSTRAINT fk_webhook_deliveries_endpoint FOREIGN KEY (tenant_id, endpoint_id) REFERENCES webhook_endpoints (tenant_id, id)
);
CREATE INDEX idx_webhook_deliveries_due ON webhook_deliveries (next_attempt_at) WHERE status = 'pending';
CREATE INDEX idx_webhook_deliveries_endpoint ON webhook_deliveries (tenant_id, endpoint_id, id DESC);

CREATE TABLE webhook_delivery_attempts (
    id          UUID PRIMARY KEY,
    tenant_id   UUID        NOT NULL,
    delivery_id UUID        NOT NULL,
    attempt_no  INT         NOT NULL,
    status_code INT,
    error       TEXT,
    duration_ms INT         NOT NULL,
    attempted_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_webhook_attempts_delivery FOREIGN KEY (tenant_id, delivery_id) REFERENCES webhook_deliveries (tenant_id, id),
    CONSTRAINT uq_webhook_attempts UNIQUE (delivery_id, attempt_no)
);
CREATE TRIGGER trg_webhook_attempts_append_only
    BEFORE UPDATE OR DELETE ON webhook_delivery_attempts
    FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
