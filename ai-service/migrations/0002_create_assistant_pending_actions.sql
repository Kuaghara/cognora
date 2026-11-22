-- Durable approval previews survive process restarts and remain bound to one Run.
CREATE TABLE IF NOT EXISTS assistant_pending_actions (
    run_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sequence_no INT UNSIGNED NOT NULL,
    tool_name VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    arguments_json JSON NOT NULL,
    args_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    preview_json JSON NOT NULL,
    status ENUM(
        'PENDING', 'APPROVED', 'REJECTED', 'EXECUTING',
        'CONSUMED', 'FAILED', 'EXPIRED'
    ) NOT NULL DEFAULT 'PENDING',
    idempotency_key VARCHAR(256) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    decided_at DATETIME(6) NULL,
    PRIMARY KEY (run_id, sequence_no),
    KEY idx_pending_status_expiry (status, expires_at),
    CONSTRAINT fk_pending_action_run
        FOREIGN KEY (run_id) REFERENCES assistant_runs (id)
        ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
