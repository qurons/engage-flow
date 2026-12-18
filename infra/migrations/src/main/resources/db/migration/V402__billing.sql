-- Plans, subscriptions and the immutable usage ledger (FR-050..FR-053).
-- Money is integer minor units with an explicit currency (UZS minor unit = tiyin, 1/100).

CREATE TABLE plans (
    id                 UUID PRIMARY KEY,
    code               TEXT        NOT NULL UNIQUE CHECK (code ~ '^[a-z0-9][a-z0-9_-]{1,40}$'),
    name               TEXT        NOT NULL,
    currency           CHAR(3)     NOT NULL,
    monthly_fee_minor  BIGINT      NOT NULL DEFAULT 0 CHECK (monthly_fee_minor >= 0),
    -- {"messages_per_month": 10000, "recipients_per_campaign": 5000}
    limits             JSONB       NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(limits) = 'object'),
    -- {"sms.segment": {"platform_fee_minor": 2000, "provider_cost_minor": 9000}, ...}
    rates              JSONB       NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(rates) = 'object'),
    active             BOOLEAN     NOT NULL DEFAULT true,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE subscriptions (
    id           UUID PRIMARY KEY,
    tenant_id    UUID        NOT NULL REFERENCES organizations (id),
    plan_id      UUID        NOT NULL REFERENCES plans (id),
    status       TEXT        NOT NULL CHECK (status IN ('active', 'past_due', 'cancelled')),
    period_start TIMESTAMPTZ NOT NULL,
    period_end   TIMESTAMPTZ NOT NULL CHECK (period_end > period_start),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_subscriptions_active ON subscriptions (tenant_id) WHERE status IN ('active', 'past_due');

-- One row per billable component of a usage source. A credit is a negative amount.
-- source_reference is the idempotency key (e.g. message attempt id), so replays never double-bill.
CREATE TABLE usage_ledger (
    id               UUID PRIMARY KEY,
    tenant_id        UUID        NOT NULL REFERENCES organizations (id),
    usage_type       TEXT        NOT NULL CHECK (usage_type ~ '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)*$'),
    component        TEXT        NOT NULL CHECK (component IN ('provider_cost', 'platform_fee', 'tax', 'credit', 'subscription')),
    quantity         BIGINT      NOT NULL CHECK (quantity >= 0),
    unit             TEXT        NOT NULL,
    amount_minor     BIGINT      NOT NULL,
    currency         CHAR(3)     NOT NULL,
    source_reference TEXT        NOT NULL CHECK (length(source_reference) BETWEEN 1 AND 200),
    campaign_id      UUID,
    occurred_at      TIMESTAMPTZ NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_usage_ledger_source UNIQUE (tenant_id, source_reference, usage_type, component),
    CONSTRAINT ck_usage_ledger_credit_sign CHECK (component <> 'credit' OR amount_minor <= 0),
    CONSTRAINT ck_usage_ledger_charge_sign CHECK (component = 'credit' OR amount_minor >= 0)
);
CREATE INDEX idx_usage_ledger_tenant ON usage_ledger (tenant_id, created_at DESC);
CREATE INDEX idx_usage_ledger_period ON usage_ledger (tenant_id, occurred_at, usage_type);
CREATE TRIGGER trg_usage_ledger_append_only
    BEFORE UPDATE OR DELETE ON usage_ledger
    FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- Default pilot plan. Prices are placeholders until the SMS provider contract is signed
-- (docs/04_TZ.md section 9); change them with a new migration, never by editing this one.
INSERT INTO plans (id, code, name, currency, monthly_fee_minor, limits, rates)
VALUES ('01936f00-0000-7000-8000-000000000001', 'pilot', 'Pilot', 'UZS', 0,
        '{"messages_per_month": 10000, "recipients_per_campaign": 5000}',
        '{"sms.segment": {"platform_fee_minor": 2000, "provider_cost_minor": 9000},
          "telegram.message": {"platform_fee_minor": 1000, "provider_cost_minor": 0}}');
