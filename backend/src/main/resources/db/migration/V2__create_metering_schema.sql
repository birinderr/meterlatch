CREATE TABLE metering.usage_ledger (
    event_id      UUID PRIMARY KEY,
    tenant_id     UUID        NOT NULL,
    feature       TEXT        NOT NULL,
    period_start  TIMESTAMPTZ NOT NULL,
    units         INTEGER     NOT NULL,
    accepted_at   TIMESTAMPTZ NOT NULL,
    processed_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_usage_ledger_tenant FOREIGN KEY (tenant_id) REFERENCES admission.tenants (id),
    CONSTRAINT ck_usage_ledger_feature CHECK (feature = 'api_calls'),
    CONSTRAINT ck_usage_ledger_units CHECK (units BETWEEN 1 AND 100)
);

CREATE INDEX idx_usage_ledger_tenant_period ON metering.usage_ledger (tenant_id, feature, period_start, processed_at DESC);

CREATE TABLE metering.usage_projection (
    tenant_id             UUID        NOT NULL,
    feature               TEXT        NOT NULL,
    period_start          TIMESTAMPTZ NOT NULL,
    total_units           INTEGER     NOT NULL DEFAULT 0,
    event_count           INTEGER     NOT NULL DEFAULT 0,
    duplicate_deliveries  INTEGER     NOT NULL DEFAULT 0,
    last_processed_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_usage_projection PRIMARY KEY (tenant_id, feature, period_start),
    CONSTRAINT fk_usage_projection_tenant FOREIGN KEY (tenant_id) REFERENCES admission.tenants (id),
    CONSTRAINT ck_usage_projection_feature CHECK (feature = 'api_calls'),
    CONSTRAINT ck_usage_projection_units CHECK (total_units >= 0),
    CONSTRAINT ck_usage_projection_count CHECK (event_count >= 0),
    CONSTRAINT ck_usage_projection_duplicates CHECK (duplicate_deliveries >= 0)
);
