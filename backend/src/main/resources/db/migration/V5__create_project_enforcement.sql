-- Enforcement for configured projects. Additive: v1 rows keep their meaning and are not moved.
CREATE TABLE control.integration_keys (
    id         UUID PRIMARY KEY,
    project_id UUID        NOT NULL,
    label      TEXT        NOT NULL,
    key_prefix TEXT        NOT NULL,
    key_hash   TEXT        NOT NULL,
    can_admit  BOOLEAN     NOT NULL,
    can_read   BOOLEAN     NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT uq_integration_keys_hash UNIQUE (key_hash),
    CONSTRAINT uq_integration_keys_project_id UNIQUE (project_id, id),
    CONSTRAINT fk_integration_keys_project FOREIGN KEY (project_id) REFERENCES control.projects (id),
    CONSTRAINT ck_integration_keys_label CHECK (char_length(label) BETWEEN 1 AND 80),
    CONSTRAINT ck_integration_keys_scope CHECK (can_admit OR can_read),
    CONSTRAINT ck_integration_keys_expiry CHECK (expires_at IS NULL OR expires_at > created_at)
);

CREATE INDEX idx_integration_keys_project ON control.integration_keys (project_id, created_at);

-- The hard limit. The plan version and limit are fixed when the month's first request arrives.
CREATE TABLE admission.project_quota_buckets (
    project_id      UUID        NOT NULL,
    customer_id     UUID        NOT NULL,
    meter_id        UUID        NOT NULL,
    period_start    TIMESTAMPTZ NOT NULL,
    period_end      TIMESTAMPTZ NOT NULL,
    plan_version_id UUID        NOT NULL,
    quota_limit     BIGINT      NOT NULL,
    used_units      BIGINT      NOT NULL DEFAULT 0,
    updated_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_project_quota_buckets PRIMARY KEY (project_id, customer_id, meter_id, period_start),
    CONSTRAINT fk_project_buckets_customer FOREIGN KEY (project_id, customer_id)
        REFERENCES control.customers (project_id, id),
    CONSTRAINT fk_project_buckets_meter FOREIGN KEY (project_id, meter_id)
        REFERENCES control.meters (project_id, id),
    CONSTRAINT fk_project_buckets_version FOREIGN KEY (project_id, plan_version_id)
        REFERENCES control.plan_versions (project_id, id),
    CONSTRAINT ck_project_buckets_period CHECK (period_end > period_start),
    CONSTRAINT ck_project_buckets_used CHECK (used_units >= 0 AND used_units <= quota_limit)
);

CREATE TABLE admission.project_decisions (
    id                  UUID PRIMARY KEY,
    project_id          UUID        NOT NULL,
    customer_id         UUID        NOT NULL,
    meter_id            UUID        NOT NULL,
    integration_key_id  UUID        NOT NULL,
    idempotency_key     TEXT        NOT NULL,
    request_fingerprint TEXT        NOT NULL,
    units               INTEGER     NOT NULL,
    period_start        TIMESTAMPTZ NOT NULL,
    period_end          TIMESTAMPTZ NOT NULL,
    status              TEXT        NOT NULL,
    response_body       JSONB,
    event_id            UUID,
    created_at          TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_project_decisions_key UNIQUE (project_id, customer_id, idempotency_key),
    CONSTRAINT uq_project_decisions_event UNIQUE (event_id),
    CONSTRAINT fk_project_decisions_customer FOREIGN KEY (project_id, customer_id)
        REFERENCES control.customers (project_id, id),
    CONSTRAINT fk_project_decisions_meter FOREIGN KEY (project_id, meter_id)
        REFERENCES control.meters (project_id, id),
    CONSTRAINT fk_project_decisions_integration_key FOREIGN KEY (project_id, integration_key_id)
        REFERENCES control.integration_keys (project_id, id),
    CONSTRAINT ck_project_decisions_units CHECK (units BETWEEN 1 AND 1000),
    CONSTRAINT ck_project_decisions_key_len CHECK (char_length(idempotency_key) BETWEEN 8 AND 128),
    CONSTRAINT ck_project_decisions_state CHECK (
        (status = 'IN_PROGRESS' AND response_body IS NULL AND event_id IS NULL)
        OR (status = 'ACCEPTED' AND response_body IS NOT NULL AND event_id IS NOT NULL)
        OR (status = 'QUOTA_EXCEEDED' AND response_body IS NOT NULL AND event_id IS NULL)
    )
);

CREATE INDEX idx_project_decisions_bucket
    ON admission.project_decisions (project_id, customer_id, meter_id, period_start, created_at DESC);

-- One outbox and one relay carry both kinds of event. Every row belongs to a tenant or a project.
ALTER TABLE admission.outbox ALTER COLUMN tenant_id DROP NOT NULL;
ALTER TABLE admission.outbox ADD COLUMN project_id UUID;
ALTER TABLE admission.outbox ADD CONSTRAINT fk_outbox_project
    FOREIGN KEY (project_id) REFERENCES control.projects (id);
ALTER TABLE admission.outbox ADD CONSTRAINT ck_outbox_owner
    CHECK (num_nonnulls(tenant_id, project_id) = 1);

CREATE TABLE metering.project_usage_ledger (
    event_id        UUID PRIMARY KEY,
    project_id      UUID        NOT NULL,
    customer_id     UUID        NOT NULL,
    meter_id        UUID        NOT NULL,
    plan_version_id UUID        NOT NULL,
    period_start    TIMESTAMPTZ NOT NULL,
    units           INTEGER     NOT NULL,
    accepted_at     TIMESTAMPTZ NOT NULL,
    processed_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_project_ledger_customer FOREIGN KEY (project_id, customer_id)
        REFERENCES control.customers (project_id, id),
    CONSTRAINT fk_project_ledger_meter FOREIGN KEY (project_id, meter_id)
        REFERENCES control.meters (project_id, id),
    CONSTRAINT ck_project_ledger_units CHECK (units BETWEEN 1 AND 1000)
);

CREATE INDEX idx_project_ledger_bucket
    ON metering.project_usage_ledger (project_id, customer_id, meter_id, period_start);

CREATE TABLE metering.project_usage_projection (
    project_id           UUID        NOT NULL,
    customer_id          UUID        NOT NULL,
    meter_id             UUID        NOT NULL,
    period_start         TIMESTAMPTZ NOT NULL,
    total_units          BIGINT      NOT NULL,
    event_count          BIGINT      NOT NULL,
    duplicate_deliveries BIGINT      NOT NULL DEFAULT 0,
    last_processed_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_project_usage_projection PRIMARY KEY (project_id, customer_id, meter_id, period_start),
    CONSTRAINT fk_project_projection_customer FOREIGN KEY (project_id, customer_id)
        REFERENCES control.customers (project_id, id),
    CONSTRAINT fk_project_projection_meter FOREIGN KEY (project_id, meter_id)
        REFERENCES control.meters (project_id, id),
    CONSTRAINT ck_project_projection_totals CHECK (total_units >= 0 AND event_count >= 0)
);
