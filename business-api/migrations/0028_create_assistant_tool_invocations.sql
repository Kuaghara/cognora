-- Audit trail of business tool invocations executed during an assistant run.
CREATE TABLE IF NOT EXISTS assistant_tool_invocations (
    id             VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id         VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tool_name      VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status         VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    arguments_json JSON NOT NULL,
    args_hash      CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    result_json    JSON NULL,
    duration_ms    BIGINT UNSIGNED NULL,
    created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_tool_run_time (run_id, created_at),
    CONSTRAINT fk_tool_invocation_run
        FOREIGN KEY (run_id) REFERENCES assistant_runs (id)
        ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
