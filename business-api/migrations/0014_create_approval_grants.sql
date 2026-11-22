-- Business-owned one-time grants for high-risk tools. ai-service cannot execute
-- plan_create/plan_delete_confirm unless the matching grant was confirmed here.
CREATE TABLE IF NOT EXISTS approval_grants (
    id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id            CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id              BIGINT UNSIGNED NOT NULL,
    space_id             BIGINT UNSIGNED NOT NULL,
    conversation_id      VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id               VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sequence_no          INT UNSIGNED NOT NULL,
    pending_tool_name    VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    execution_tool_name  VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    execution_args_hash  CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    preview_json         JSON NOT NULL,
    status               ENUM('CONFIRMED', 'CONSUMED', 'EXPIRED') NOT NULL DEFAULT 'CONFIRMED',
    expires_at           DATETIME(6) NOT NULL,
    created_at           DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    consumed_at          DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_approval_public_id (public_id),
    UNIQUE KEY uk_approval_run_sequence (run_id, sequence_no),
    KEY idx_approval_status_expiry (status, expires_at),
    CONSTRAINT fk_approval_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_approval_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
