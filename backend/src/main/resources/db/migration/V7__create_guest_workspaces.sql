-- A visitor without an account can try the product in a workspace that expires.
-- Additive: nothing existing is changed. Every table here disappears with its workspace, which
-- cleanup deletes after all requests accepted before the expiry have been written down.
CREATE TABLE control.guest_users (
    user_id      UUID PRIMARY KEY,
    workspace_id UUID        NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_guest_users_user FOREIGN KEY (user_id) REFERENCES control.users (id),
    CONSTRAINT fk_guest_users_workspace FOREIGN KEY (workspace_id) REFERENCES control.workspaces (id)
);

CREATE INDEX idx_guest_users_workspace ON control.guest_users (workspace_id);

-- How much of its allowance a guest has used. Standard workspaces have no row here.
CREATE TABLE control.guest_usage (
    workspace_id     UUID    PRIMARY KEY,
    -- The playground key. Its secret is never returned, so a visitor's browser never holds it.
    playground_key_id UUID   NOT NULL,
    runs_used        INTEGER NOT NULL DEFAULT 0,
    attempts_used    INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT fk_guest_usage_workspace FOREIGN KEY (workspace_id) REFERENCES control.workspaces (id),
    CONSTRAINT ck_guest_usage_counts CHECK (runs_used >= 0 AND attempts_used >= 0)
);

-- Requests a guest made through the playground, with how long each one took.
CREATE TABLE control.playground_attempts (
    id             UUID PRIMARY KEY,
    workspace_id   UUID        NOT NULL,
    run_id         UUID,
    sequence       INTEGER     NOT NULL,
    operation_id   TEXT        NOT NULL,
    customer_id    TEXT        NOT NULL,
    meter_key      TEXT        NOT NULL,
    units          INTEGER     NOT NULL,
    http_status    INTEGER,
    code           TEXT,
    decision_id    UUID,
    event_id       UUID,
    replayed       BOOLEAN     NOT NULL,
    duration_ms    INTEGER,
    retry_after    INTEGER,
    created_at     TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_playground_attempts_workspace FOREIGN KEY (workspace_id) REFERENCES control.workspaces (id),
    CONSTRAINT ck_playground_attempts_units CHECK (units BETWEEN 1 AND 1000),
    CONSTRAINT ck_playground_attempts_sequence CHECK (sequence >= 1)
);

CREATE INDEX idx_playground_attempts_workspace ON control.playground_attempts (workspace_id, created_at DESC);
