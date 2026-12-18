-- Progress of turning a campaign execution (audience snapshot) into messages.
-- Messages are created in batches; the campaign completes once creation is done and every
-- message has left the send pipeline.
CREATE TABLE campaign_dispatches (
    execution_id      UUID PRIMARY KEY,
    tenant_id         UUID        NOT NULL REFERENCES organizations (id),
    campaign_id       UUID        NOT NULL,
    last_customer_id  UUID,
    created_count     INT         NOT NULL DEFAULT 0,
    creation_done_at  TIMESTAMPTZ,
    completed_at      TIMESTAMPTZ,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_campaign_dispatches_open ON campaign_dispatches (tenant_id, campaign_id) WHERE completed_at IS NULL;
