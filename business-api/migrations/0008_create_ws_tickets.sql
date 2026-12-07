-- WebSocket tickets are one-time, short-lived bearer material stored only as hashes.
CREATE TABLE IF NOT EXISTS ws_tickets (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id     BIGINT UNSIGNED NOT NULL,
    space_id    BIGINT UNSIGNED NOT NULL,
    purpose     VARCHAR(32) NOT NULL,
    resource_id VARCHAR(64) NULL,
    token_hash  CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    expires_at  DATETIME(6) NOT NULL,
    used_at     DATETIME(6) NULL,
    created_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_ws_ticket_hash (token_hash),
    KEY idx_ws_ticket_user_space_expiry (user_id, space_id, expires_at),
    KEY idx_ws_ticket_used (used_at),
    CONSTRAINT fk_ws_ticket_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_ws_ticket_user_space FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id) ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;