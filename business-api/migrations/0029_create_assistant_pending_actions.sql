-- Unified high-risk approval table where Go executes approved mutations inside one local MySQL transaction.
CREATE TABLE IF NOT EXISTS assistant_pending_actions (
    run_id         VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sequence_no    INT UNSIGNED NOT NULL,
    user_id        BIGINT UNSIGNED NOT NULL,
    space_id       BIGINT UNSIGNED NOT NULL,
    tool_name      VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    arguments_json JSON NOT NULL,
    payload_hash   CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    preview_json   JSON NOT NULL,
    status         ENUM(
        'PENDING', 'EXECUTING', 'CONSUMED', 'REJECTED', 'EXPIRED', 'FAILED'
    ) NOT NULL DEFAULT 'PENDING',
    created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_at     DATETIME(6) NOT NULL,
    decided_at     DATETIME(6) NULL,
    PRIMARY KEY (run_id, sequence_no),
    KEY idx_pending_status_expiry (status, expires_at),
    KEY idx_pending_user_space (user_id, space_id),
    CONSTRAINT fk_pending_action_run
        FOREIGN KEY (run_id) REFERENCES assistant_runs (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_pending_action_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_pending_action_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
