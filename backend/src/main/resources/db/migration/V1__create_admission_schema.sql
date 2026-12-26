CREATE SCHEMA IF NOT EXISTS admission;
CREATE SCHEMA IF NOT EXISTS metering;

CREATE TABLE admission.tenants (
    id              UUID PRIMARY KEY,
    name            TEXT        NOT NULL,
    api_key_hash    TEXT        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    active          BOOLEAN     NOT NULL DEFAULT TRUE,
    demo_expires_at TIMESTAMPTZ,
    CONSTRAINT uq_tenants_api_key_hash UNIQUE (api_key_hash),
    CONSTRAINT ck_tenants_name_len CHECK (char_length(name) BETWEEN 1 AND 120)
);

CREATE TABLE admission.plans (
    id                   UUID PRIMARY KEY,
    name                 TEXT        NOT NULL,
    monthly_limit        INTEGER     NOT NULL,
    rate_limit           INTEGER     NOT NULL,
    rate_window_seconds  INTEGER     NOT NULL,
    CONSTRAINT uq_plans_name UNIQUE (name),
    CONSTRAINT ck_plans_monthly_limit CHECK (monthly_limit BETWEEN 1 AND 10000000),
    CONSTRAINT ck_plans_rate_limit CHECK (rate_limit BETWEEN 1 AND 100000),
    CONSTRAINT ck_plans_rate_window CHECK (rate_window_seconds BETWEEN 1 AND 3600)
);

CREATE TABLE admission.tenant_plans (
    tenant_id           UUID        NOT NULL,
    plan_id             UUID        NOT NULL,
    period_start        TIMESTAMPTZ NOT NULL,
    period_end          TIMESTAMPTZ NOT NULL,
    monthly_limit       INTEGER     NOT NULL,
    rate_limit          INTEGER     NOT NULL,
    rate_window_seconds INTEGER     NOT NULL,
    CONSTRAINT pk_tenant_plans PRIMARY KEY (tenant_id, period_start),
    CONSTRAINT fk_tenant_plans_tenant FOREIGN KEY (tenant_id) REFERENCES admission.tenants (id),
    CONSTRAINT fk_tenant_plans_plan FOREIGN KEY (plan_id) REFERENCES admission.plans (id),
    CONSTRAINT ck_tenant_plans_period CHECK (period_end > period_start),
    CONSTRAINT ck_tenant_plans_monthly_limit CHECK (monthly_limit BETWEEN 1 AND 10000000)
);

CREATE TABLE admission.quota_buckets (
    tenant_id    UUID        NOT NULL,
    feature      TEXT        NOT NULL,
    period_start TIMESTAMPTZ NOT NULL,
    period_end   TIMESTAMPTZ NOT NULL,
    quota_limit  INTEGER     NOT NULL,
    used_units   INTEGER     NOT NULL DEFAULT 0,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_quota_buckets PRIMARY KEY (tenant_id, feature, period_start),
    CONSTRAINT fk_quota_buckets_tenant FOREIGN KEY (tenant_id) REFERENCES admission.tenants (id),
    CONSTRAINT ck_quota_buckets_feature CHECK (feature = 'api_calls'),
    CONSTRAINT ck_quota_buckets_period CHECK (period_end > period_start),
    CONSTRAINT ck_quota_buckets_limit CHECK (quota_limit >= 1),
    CONSTRAINT ck_quota_buckets_used CHECK (used_units >= 0 AND used_units <= quota_limit)
);

CREATE TABLE admission.decisions (
    id                  UUID PRIMARY KEY,
    tenant_id           UUID        NOT NULL,
    idempotency_key     TEXT        NOT NULL,
    request_fingerprint TEXT        NOT NULL,
    feature             TEXT        NOT NULL,
    units               INTEGER     NOT NULL,
    period_start        TIMESTAMPTZ NOT NULL,
    period_end          TIMESTAMPTZ NOT NULL,
    status              TEXT        NOT NULL,
    http_status         INTEGER,
    response_body       JSONB,
    event_id            UUID,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_decisions_tenant FOREIGN KEY (tenant_id) REFERENCES admission.tenants (id),
    CONSTRAINT uq_decisions_tenant_key UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT ck_decisions_units CHECK (units BETWEEN 1 AND 100),
    CONSTRAINT ck_decisions_feature CHECK (feature = 'api_calls'),
    CONSTRAINT ck_decisions_status CHECK (status IN ('IN_PROGRESS', 'ACCEPTED', 'QUOTA_EXCEEDED')),
    CONSTRAINT ck_decisions_key_len CHECK (char_length(idempotency_key) BETWEEN 8 AND 128),
    CONSTRAINT ck_decisions_finalized CHECK (
        (status = 'IN_PROGRESS' AND http_status IS NULL AND response_body IS NULL AND event_id IS NULL)
        OR (status = 'ACCEPTED' AND http_status = 200 AND response_body IS NOT NULL AND event_id IS NOT NULL)
        OR (status = 'QUOTA_EXCEEDED' AND http_status = 429 AND response_body IS NOT NULL AND event_id IS NULL)
    )
);

CREATE INDEX idx_decisions_tenant_created ON admission.decisions (tenant_id, created_at DESC);
CREATE INDEX idx_decisions_event_id ON admission.decisions (event_id) WHERE event_id IS NOT NULL;

CREATE TABLE admission.outbox (
    id               UUID PRIMARY KEY,
    event_id         UUID        NOT NULL,
    tenant_id        UUID        NOT NULL,
    topic            TEXT        NOT NULL,
    partition_key    TEXT        NOT NULL,
    payload          JSONB       NOT NULL,
    state            TEXT        NOT NULL,
    attempts         INTEGER     NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    lease_token      UUID,
    lease_expires_at TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at     TIMESTAMPTZ,
    error_summary    TEXT,
    CONSTRAINT fk_outbox_tenant FOREIGN KEY (tenant_id) REFERENCES admission.tenants (id),
    CONSTRAINT ck_outbox_state CHECK (state IN ('PENDING', 'LEASED', 'PUBLISHED', 'FAILED')),
    CONSTRAINT ck_outbox_attempts CHECK (attempts >= 0)
);

CREATE INDEX idx_outbox_pending ON admission.outbox (state, next_attempt_at, lease_expires_at);
CREATE INDEX idx_outbox_event_id ON admission.outbox (event_id);
CREATE INDEX idx_outbox_tenant_created ON admission.outbox (tenant_id, created_at DESC);

CREATE TABLE admission.reconciliation_actions (
    id           UUID PRIMARY KEY,
    tenant_id    UUID        NOT NULL,
    feature      TEXT        NOT NULL,
    period_start TIMESTAMPTZ NOT NULL,
    action       TEXT        NOT NULL,
    event_id     UUID,
    requester    TEXT        NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_recon_tenant FOREIGN KEY (tenant_id) REFERENCES admission.tenants (id),
    CONSTRAINT ck_recon_action CHECK (action IN ('SIGNAL', 'REPLAY'))
);

CREATE INDEX idx_recon_tenant_created ON admission.reconciliation_actions (tenant_id, created_at DESC);
