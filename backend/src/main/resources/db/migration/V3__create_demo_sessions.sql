CREATE TABLE admission.demo_sessions (
    tenant_id       UUID PRIMARY KEY,
    scenario        TEXT        NOT NULL,
    runs_used       INTEGER     NOT NULL DEFAULT 0,
    run_token       UUID,
    run_lease_until TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_demo_sessions_tenant FOREIGN KEY (tenant_id) REFERENCES admission.tenants (id),
    CONSTRAINT ck_demo_sessions_scenario CHECK (
        scenario IN ('NORMAL', 'QUOTA', 'IDEMPOTENCY', 'RATE_LIMIT', 'DELAYED')
    ),
    CONSTRAINT ck_demo_sessions_runs CHECK (runs_used >= 0)
);

CREATE INDEX idx_tenants_demo_expiry ON admission.tenants (demo_expires_at) WHERE demo_expires_at IS NOT NULL;
