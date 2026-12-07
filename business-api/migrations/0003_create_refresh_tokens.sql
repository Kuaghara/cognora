-- Refresh tokens are stored as hashes and rotate within a device-bound family.
CREATE TABLE IF NOT EXISTS refresh_tokens (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id      BIGINT UNSIGNED NOT NULL,
    device_id    VARCHAR(128) NOT NULL,
    family_id    CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    token_hash   CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    rotated_from BIGINT UNSIGNED NULL,
    rotated_to   BIGINT UNSIGNED NULL,
    last_used_at DATETIME(6) NULL,
    expires_at   DATETIME(6) NOT NULL,
    revoked_at   DATETIME(6) NULL,
    created_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_refresh_token_hash (token_hash),
    KEY idx_refresh_user_device (user_id, device_id, revoked_at),
    KEY idx_refresh_family (family_id, revoked_at),
    KEY idx_refresh_rotated_from (rotated_from),
    KEY idx_refresh_rotated_to (rotated_to),
    CONSTRAINT fk_refresh_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_refresh_rotated_from
        FOREIGN KEY (rotated_from) REFERENCES refresh_tokens (id)
        ON DELETE SET NULL ON UPDATE RESTRICT,
    CONSTRAINT fk_refresh_rotated_to
        FOREIGN KEY (rotated_to) REFERENCES refresh_tokens (id)
        ON DELETE SET NULL ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
