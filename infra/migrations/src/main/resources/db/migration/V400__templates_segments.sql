-- Templates (FR-030, FR-031) and segments (audience module). Step 4 migrations use V400+.

CREATE TABLE templates (
    id             UUID PRIMARY KEY,
    tenant_id      UUID        NOT NULL REFERENCES organizations (id),
    name           TEXT        NOT NULL CHECK (length(name) BETWEEN 1 AND 200),
    channel        TEXT        NOT NULL CHECK (channel IN ('sms', 'telegram')),
    purpose        TEXT        NOT NULL CHECK (purpose IN ('marketing', 'transactional')),
    status         TEXT        NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'archived')),
    latest_version INT         NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_templates_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_templates_name UNIQUE (tenant_id, name)
);
CREATE INDEX idx_templates_tenant ON templates (tenant_id, id DESC);

-- Every edit creates a new immutable version; campaigns pin the version they were launched with.
-- contents maps locale -> body, e.g. {"uz": "Salom {{attributes.first_name}}", "ru": "..."}.
CREATE TABLE template_versions (
    id             UUID PRIMARY KEY,
    tenant_id      UUID        NOT NULL,
    template_id    UUID        NOT NULL,
    version        INT         NOT NULL CHECK (version >= 1),
    default_locale VARCHAR(12) NOT NULL,
    contents       JSONB       NOT NULL CHECK (jsonb_typeof(contents) = 'object'),
    variables      TEXT[]      NOT NULL DEFAULT '{}',
    created_by     UUID,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_template_versions_template FOREIGN KEY (tenant_id, template_id) REFERENCES templates (tenant_id, id),
    CONSTRAINT uq_template_versions UNIQUE (template_id, version),
    CONSTRAINT uq_template_versions_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_template_versions_default_locale CHECK (contents ? default_locale)
);
CREATE TRIGGER trg_template_versions_append_only
    BEFORE UPDATE OR DELETE ON template_versions
    FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- Segment definitions are a small JSON rule language compiled to parameterized SQL
-- (see uz.engageflow.platform.audience.SegmentCompiler). Never raw SQL.
CREATE TABLE segments (
    id          UUID PRIMARY KEY,
    tenant_id   UUID        NOT NULL REFERENCES organizations (id),
    name        TEXT        NOT NULL CHECK (length(name) BETWEEN 1 AND 200),
    definition  JSONB       NOT NULL CHECK (jsonb_typeof(definition) = 'object'),
    version     INT         NOT NULL DEFAULT 1,
    status      TEXT        NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'archived')),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_segments_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT uq_segments_name UNIQUE (tenant_id, name)
);
CREATE INDEX idx_segments_tenant ON segments (tenant_id, id DESC);

-- Attribute filters in segments use the JSONB containment / key operators.
CREATE INDEX idx_customers_attributes ON customers USING gin (attributes jsonb_path_ops);
