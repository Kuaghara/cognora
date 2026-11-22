-- Business-side authority for delegated AI Run leases.
CREATE TABLE IF NOT EXISTS run_leases (
    run_id CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    lease_id CHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    lease_generation BIGINT UNSIGNED NOT NULL,
    user_id BIGINT UNSIGNED NOT NULL,
    space_id BIGINT UNSIGNED NOT NULL,
    conversation_id CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    status ENUM('ACTIVE', 'REVOKED') NOT NULL DEFAULT 'ACTIVE',
    expires_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (run_id),
    KEY idx_run_leases_active (status, expires_at),
    KEY idx_run_leases_scope (user_id, space_id, conversation_id),
    CONSTRAINT fk_run_leases_user FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_run_leases_space FOREIGN KEY (space_id) REFERENCES learning_spaces (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_run_leases_generation CHECK (lease_generation > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
