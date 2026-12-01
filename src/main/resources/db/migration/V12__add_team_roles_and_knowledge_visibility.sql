-- M1: Team RBAC roles and knowledge-base visibility scopes.
-- Existing guests and legacy registered users do not automatically become team members.

CREATE TABLE IF NOT EXISTS user_roles (
    user_id BIGINT NOT NULL,
    role VARCHAR(32) NOT NULL,
    granted_by BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, role),
    KEY idx_user_roles_role (role),
    CONSTRAINT fk_user_roles_user
        FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

ALTER TABLE knowledge_bases
    ADD COLUMN visibility_scope VARCHAR(32) NOT NULL DEFAULT 'PRIVATE' AFTER is_public,
    ADD KEY idx_kb_visibility_status_created (visibility_scope, status, deletion_status, created_at DESC);

UPDATE knowledge_bases
SET visibility_scope = CASE
    WHEN is_public = 1 THEN 'TEAM_ALL'
    ELSE 'PRIVATE'
END;
