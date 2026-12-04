-- Individual turn executions (new message, input resume, approval summary) within a run.
CREATE TABLE IF NOT EXISTS assistant_run_turns (
    id                   VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id               VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id           VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    client_message_id    VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    input_kind           VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    state_version_before BIGINT UNSIGNED NOT NULL,
    state_version_after  BIGINT UNSIGNED NULL,
    status               VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    started_at           DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    finished_at          DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_run_turn_request (request_id),
    KEY idx_run_turn_run_time (run_id, started_at),
    CONSTRAINT fk_run_turn_run
        FOREIGN KEY (run_id) REFERENCES assistant_runs (id)
        ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
