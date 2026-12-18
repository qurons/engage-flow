-- Campaign lifecycle and audience snapshots (FR-032..FR-035).

CREATE TABLE campaigns (
    id              UUID PRIMARY KEY,
    tenant_id       UUID        NOT NULL REFERENCES organizations (id),
    name            TEXT        NOT NULL CHECK (length(name) BETWEEN 1 AND 200),
    channel         TEXT        NOT NULL CHECK (channel IN ('sms', 'telegram')),
    purpose         TEXT        NOT NULL CHECK (purpose IN ('marketing', 'transactional')),
    template_id     UUID        NOT NULL,
    segment_id      UUID        NOT NULL,
    status          TEXT        NOT NULL DEFAULT 'draft'
                    CHECK (status IN ('draft', 'scheduled', 'running', 'completed', 'cancelled')),
    scheduled_at    TIMESTAMPTZ,
    launched_at     TIMESTAMPTZ,
    launched_by     UUID,
    created_by      UUID,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_campaigns_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT fk_campaigns_template FOREIGN KEY (tenant_id, template_id) REFERENCES templates (tenant_id, id),
    CONSTRAINT fk_campaigns_segment FOREIGN KEY (tenant_id, segment_id) REFERENCES segments (tenant_id, id)
);
CREATE INDEX idx_campaigns_status ON campaigns (tenant_id, status, created_at DESC);

-- One immutable audience snapshot per launch; its id is the campaign execution id.
-- The worker (messaging) turns recipients into messages and re-checks consent and
-- suppression at dispatch time.
CREATE TABLE campaign_audiences (
    id                     UUID PRIMARY KEY,
    tenant_id              UUID        NOT NULL,
    campaign_id            UUID        NOT NULL,
    template_version_id    UUID        NOT NULL,
    segment_version        INT         NOT NULL,
    segment_definition     JSONB       NOT NULL,
    recipient_count        INT         NOT NULL CHECK (recipient_count >= 0),
    estimated_units        BIGINT      NOT NULL CHECK (estimated_units >= 0),
    estimated_amount_minor BIGINT      NOT NULL CHECK (estimated_amount_minor >= 0),
    currency               CHAR(3)     NOT NULL,
    dispatch_at            TIMESTAMPTZ NOT NULL,
    created_by             UUID,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_campaign_audiences_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_campaign_audiences_campaign UNIQUE (campaign_id),
    CONSTRAINT fk_campaign_audiences_campaign FOREIGN KEY (tenant_id, campaign_id) REFERENCES campaigns (tenant_id, id),
    CONSTRAINT fk_campaign_audiences_version FOREIGN KEY (tenant_id, template_version_id) REFERENCES template_versions (tenant_id, id)
);
CREATE TRIGGER trg_campaign_audiences_append_only
    BEFORE UPDATE OR DELETE ON campaign_audiences
    FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

CREATE TABLE campaign_recipients (
    tenant_id   UUID        NOT NULL,
    audience_id UUID        NOT NULL,
    customer_id UUID        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, audience_id, customer_id),
    CONSTRAINT fk_campaign_recipients_audience FOREIGN KEY (tenant_id, audience_id) REFERENCES campaign_audiences (tenant_id, id),
    CONSTRAINT fk_campaign_recipients_customer FOREIGN KEY (tenant_id, customer_id) REFERENCES customers (tenant_id, id)
);
CREATE TRIGGER trg_campaign_recipients_append_only
    BEFORE UPDATE OR DELETE ON campaign_recipients
    FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
