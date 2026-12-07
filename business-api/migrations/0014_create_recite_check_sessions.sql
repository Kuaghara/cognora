-- Durable recite check sessions snapshot target article text for on-device or server ASR paths.
CREATE TABLE IF NOT EXISTS recite_check_sessions (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id         CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id           BIGINT UNSIGNED NOT NULL,
    space_id          BIGINT UNSIGNED NOT NULL,
    article_id        BIGINT UNSIGNED NOT NULL,
    status            VARCHAR(16) NOT NULL,
    article_title     VARCHAR(200) NOT NULL,
    target_text       LONGTEXT NOT NULL,
    started_at        DATETIME(6) NOT NULL,
    expires_at        DATETIME(6) NOT NULL,
    finish_started_at DATETIME(6) NULL,
    finished_at       DATETIME(6) NULL,
    confirmed_at      DATETIME(6) NULL,
    cancelled_at      DATETIME(6) NULL,
    created_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_recite_check_public_id (public_id),
    KEY idx_recite_check_user_space (user_id, space_id, status, expires_at),
    KEY idx_recite_check_owner_article (user_id, space_id, article_id),
    CONSTRAINT fk_recite_check_sessions_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_recite_check_sessions_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_recite_check_sessions_article
        FOREIGN KEY (user_id, space_id, article_id)
        REFERENCES recite_articles (user_id, space_id, id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_recite_check_sessions_status
        CHECK (status IN ('ACTIVE', 'FINISHING', 'FINISHED', 'CONFIRMED', 'CANCELLED', 'EXPIRED')),
    CONSTRAINT chk_recite_check_sessions_expiry
        CHECK (expires_at > started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
