-- Append-only state transition audit log for assistant runs.
CREATE TABLE IF NOT EXISTS assistant_run_transitions (
    id          VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id      VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    from_status VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    to_status   VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    event_type  VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    actor_type  VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    actor_id    VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    reason_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_run_transition_time (run_id, created_at, id),
    CONSTRAINT fk_run_transition_run
        FOREIGN KEY (run_id) REFERENCES assistant_runs (id)
        ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
