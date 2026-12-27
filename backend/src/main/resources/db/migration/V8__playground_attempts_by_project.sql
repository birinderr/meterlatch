-- A signed-in owner can use the playground on one product. Attempts stay with that product.
-- V7 is already applied, so this is additive. Guest rows belong to the visit's only product.
ALTER TABLE control.playground_attempts ADD COLUMN project_id UUID;

UPDATE control.playground_attempts a
SET project_id = (
    SELECT p.id FROM control.projects p
    WHERE p.workspace_id = a.workspace_id
    ORDER BY p.created_at, p.id
    LIMIT 1
);

DELETE FROM control.playground_attempts WHERE project_id IS NULL;

ALTER TABLE control.playground_attempts
    ALTER COLUMN project_id SET NOT NULL,
    ADD CONSTRAINT fk_playground_attempts_project
        FOREIGN KEY (project_id) REFERENCES control.projects (id);

CREATE INDEX idx_playground_attempts_project
    ON control.playground_attempts (project_id, created_at DESC);
