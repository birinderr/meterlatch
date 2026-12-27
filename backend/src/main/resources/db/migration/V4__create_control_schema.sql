-- Product configuration owned by human operators. Additive: the v1 tables are not changed.
-- Composite foreign keys carry project_id, so a row can never point at another project's data.
CREATE SCHEMA IF NOT EXISTS control;

CREATE TABLE control.users (
    id            UUID PRIMARY KEY,
    email         TEXT        NOT NULL,
    password_hash TEXT        NOT NULL,
    status        TEXT        NOT NULL DEFAULT 'ACTIVE',
    created_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT ck_users_email CHECK (email = lower(email) AND char_length(email) BETWEEN 3 AND 254),
    CONSTRAINT ck_users_status CHECK (status IN ('ACTIVE', 'DISABLED'))
);

CREATE TABLE control.sessions (
    id         UUID PRIMARY KEY,
    user_id    UUID        NOT NULL,
    token_hash TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT uq_sessions_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_sessions_user FOREIGN KEY (user_id) REFERENCES control.users (id),
    CONSTRAINT ck_sessions_expiry CHECK (expires_at > created_at)
);

CREATE INDEX idx_sessions_user ON control.sessions (user_id, expires_at);

CREATE TABLE control.workspaces (
    id         UUID PRIMARY KEY,
    name       TEXT        NOT NULL,
    type       TEXT        NOT NULL DEFAULT 'STANDARD',
    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_workspaces_name CHECK (char_length(name) BETWEEN 1 AND 80),
    CONSTRAINT ck_workspaces_type CHECK (
        (type = 'STANDARD' AND expires_at IS NULL) OR (type = 'GUEST' AND expires_at IS NOT NULL)
    )
);

CREATE TABLE control.workspace_memberships (
    workspace_id UUID        NOT NULL,
    user_id      UUID        NOT NULL,
    role         TEXT        NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_workspace_memberships PRIMARY KEY (workspace_id, user_id),
    CONSTRAINT fk_memberships_workspace FOREIGN KEY (workspace_id) REFERENCES control.workspaces (id),
    CONSTRAINT fk_memberships_user FOREIGN KEY (user_id) REFERENCES control.users (id),
    CONSTRAINT ck_memberships_role CHECK (role IN ('OWNER', 'VIEWER'))
);

CREATE INDEX idx_memberships_user ON control.workspace_memberships (user_id);

CREATE TABLE control.projects (
    id           UUID PRIMARY KEY,
    workspace_id UUID        NOT NULL,
    slug         TEXT        NOT NULL,
    name         TEXT        NOT NULL,
    status       TEXT        NOT NULL DEFAULT 'ACTIVE',
    created_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_projects_slug UNIQUE (workspace_id, slug),
    CONSTRAINT fk_projects_workspace FOREIGN KEY (workspace_id) REFERENCES control.workspaces (id),
    CONSTRAINT ck_projects_name CHECK (char_length(name) BETWEEN 1 AND 80),
    CONSTRAINT ck_projects_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE TABLE control.meters (
    id           UUID PRIMARY KEY,
    project_id   UUID        NOT NULL,
    key          TEXT        NOT NULL,
    display_name TEXT        NOT NULL,
    unit_label   TEXT        NOT NULL,
    status       TEXT        NOT NULL DEFAULT 'ACTIVE',
    created_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_meters_key UNIQUE (project_id, key),
    CONSTRAINT uq_meters_project_id UNIQUE (project_id, id),
    CONSTRAINT fk_meters_project FOREIGN KEY (project_id) REFERENCES control.projects (id),
    CONSTRAINT ck_meters_key CHECK (key ~ '^[a-z][a-z0-9_]{1,62}$'),
    CONSTRAINT ck_meters_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE TABLE control.plans (
    id         UUID PRIMARY KEY,
    project_id UUID        NOT NULL,
    key        TEXT        NOT NULL,
    name       TEXT        NOT NULL,
    status     TEXT        NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_control_plans_key UNIQUE (project_id, key),
    CONSTRAINT uq_control_plans_project_id UNIQUE (project_id, id),
    CONSTRAINT fk_control_plans_project FOREIGN KEY (project_id) REFERENCES control.projects (id),
    CONSTRAINT ck_control_plans_key CHECK (key ~ '^[a-z][a-z0-9_]{1,62}$'),
    CONSTRAINT ck_control_plans_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE TABLE control.plan_versions (
    id           UUID PRIMARY KEY,
    project_id   UUID        NOT NULL,
    plan_id      UUID        NOT NULL,
    version      INTEGER     NOT NULL,
    status       TEXT        NOT NULL DEFAULT 'DRAFT',
    created_at   TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ,
    CONSTRAINT uq_plan_versions_number UNIQUE (plan_id, version),
    CONSTRAINT uq_plan_versions_project_id UNIQUE (project_id, id),
    CONSTRAINT fk_plan_versions_plan FOREIGN KEY (project_id, plan_id) REFERENCES control.plans (project_id, id),
    CONSTRAINT ck_plan_versions_number CHECK (version >= 1),
    CONSTRAINT ck_plan_versions_status CHECK (
        (status = 'DRAFT' AND published_at IS NULL) OR (status = 'PUBLISHED' AND published_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_plan_versions_one_draft ON control.plan_versions (plan_id) WHERE status = 'DRAFT';

CREATE TABLE control.plan_meter_limits (
    project_id          UUID    NOT NULL,
    plan_version_id     UUID    NOT NULL,
    meter_id            UUID    NOT NULL,
    monthly_quota       BIGINT  NOT NULL,
    rate_limit_requests INTEGER NOT NULL,
    rate_window_seconds INTEGER NOT NULL,
    CONSTRAINT pk_plan_meter_limits PRIMARY KEY (plan_version_id, meter_id),
    CONSTRAINT fk_plan_limits_version FOREIGN KEY (project_id, plan_version_id)
        REFERENCES control.plan_versions (project_id, id),
    CONSTRAINT fk_plan_limits_meter FOREIGN KEY (project_id, meter_id) REFERENCES control.meters (project_id, id),
    CONSTRAINT ck_plan_limits_quota CHECK (monthly_quota BETWEEN 1 AND 1000000000),
    CONSTRAINT ck_plan_limits_rate CHECK (rate_limit_requests BETWEEN 1 AND 100000),
    CONSTRAINT ck_plan_limits_window CHECK (rate_window_seconds BETWEEN 1 AND 3600)
);

CREATE INDEX idx_plan_limits_meter ON control.plan_meter_limits (project_id, meter_id);

CREATE TABLE control.customers (
    id           UUID PRIMARY KEY,
    project_id   UUID        NOT NULL,
    external_id  TEXT        NOT NULL,
    display_name TEXT,
    status       TEXT        NOT NULL DEFAULT 'ACTIVE',
    created_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_customers_external_id UNIQUE (project_id, external_id),
    CONSTRAINT uq_customers_project_id UNIQUE (project_id, id),
    CONSTRAINT fk_customers_project FOREIGN KEY (project_id) REFERENCES control.projects (id),
    CONSTRAINT ck_customers_external_id CHECK (char_length(external_id) BETWEEN 1 AND 128),
    CONSTRAINT ck_customers_status CHECK (status IN ('ACTIVE', 'DISABLED'))
);

-- The plan for a month is the latest assignment starting on or before that month.
CREATE TABLE control.customer_plan_assignments (
    id                     UUID PRIMARY KEY,
    project_id             UUID        NOT NULL,
    customer_id            UUID        NOT NULL,
    plan_version_id        UUID        NOT NULL,
    effective_period_start TIMESTAMPTZ NOT NULL,
    assigned_at            TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_assignments_period UNIQUE (customer_id, effective_period_start),
    CONSTRAINT fk_assignments_customer FOREIGN KEY (project_id, customer_id)
        REFERENCES control.customers (project_id, id),
    CONSTRAINT fk_assignments_version FOREIGN KEY (project_id, plan_version_id)
        REFERENCES control.plan_versions (project_id, id),
    CONSTRAINT ck_assignments_month_start CHECK (
        effective_period_start = date_trunc('month', effective_period_start, 'UTC')
    )
);

CREATE INDEX idx_assignments_version ON control.customer_plan_assignments (project_id, plan_version_id);

CREATE TABLE control.audit_log (
    id            UUID PRIMARY KEY,
    workspace_id  UUID        NOT NULL,
    project_id    UUID,
    actor_user_id UUID,
    action        TEXT        NOT NULL,
    target_id     UUID        NOT NULL,
    summary       TEXT        NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_audit_workspace FOREIGN KEY (workspace_id) REFERENCES control.workspaces (id),
    CONSTRAINT fk_audit_project FOREIGN KEY (project_id) REFERENCES control.projects (id),
    CONSTRAINT fk_audit_actor FOREIGN KEY (actor_user_id) REFERENCES control.users (id),
    CONSTRAINT ck_audit_summary CHECK (char_length(summary) <= 300)
);

CREATE INDEX idx_audit_scope ON control.audit_log (workspace_id, project_id, created_at DESC);
