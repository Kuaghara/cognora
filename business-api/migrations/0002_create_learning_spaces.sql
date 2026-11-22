-- Each user may have many spaces but at most one active, non-deleted space.
CREATE TABLE IF NOT EXISTS learning_spaces (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id      CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id        BIGINT UNSIGNED NOT NULL,
    name           VARCHAR(128) NOT NULL,
    template_type  VARCHAR(32) NOT NULL,
    goal           VARCHAR(255) NULL,
    target_date    DATE NULL,
    description    VARCHAR(500) NULL,
    is_active      TINYINT(1) NOT NULL DEFAULT 0,
    is_deleted     TINYINT(1) NOT NULL DEFAULT 0,
    active_user_id BIGINT UNSIGNED GENERATED ALWAYS AS (
        CASE WHEN is_active = 1 AND is_deleted = 0 THEN user_id ELSE NULL END
    ) STORED,
    created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    deleted_at     DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_spaces_public_id (public_id),
    UNIQUE KEY uk_spaces_user_id_id (user_id, id),
    UNIQUE KEY uk_spaces_one_active_per_user (active_user_id),
    KEY idx_spaces_user_active (user_id, is_deleted, is_active),
    KEY idx_spaces_user_updated (user_id, is_deleted, updated_at),
    KEY idx_spaces_user_template (user_id, template_type),
    CONSTRAINT fk_spaces_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_spaces_is_active CHECK (is_active IN (0, 1)),
    CONSTRAINT chk_spaces_is_deleted CHECK (is_deleted IN (0, 1)),
    CONSTRAINT chk_spaces_not_active_deleted CHECK (NOT (is_active = 1 AND is_deleted = 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;