-- Confirmed recite check results preserve deterministic accuracy and AI/rule suggestions.
CREATE TABLE IF NOT EXISTS recite_records (
    id                        BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id                 CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id                   BIGINT UNSIGNED NOT NULL,
    space_id                  BIGINT UNSIGNED NOT NULL,
    article_id                BIGINT UNSIGNED NOT NULL,
    check_session_id          CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    idempotency_key_hash      CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_hash              CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    article_title             VARCHAR(200) NOT NULL,
    target_text               LONGTEXT NOT NULL,
    asr_text                  LONGTEXT NOT NULL,
    normalized_asr_text       LONGTEXT NOT NULL,
    asr_confidence            DECIMAL(5,4) NULL,
    accuracy                  DECIMAL(5,2) NOT NULL,
    missing_words_json        JSON NOT NULL,
    wrong_words_json          JSON NOT NULL,
    low_confidence_words_json JSON NOT NULL,
    suggestion                TEXT NOT NULL,
    low_accuracy              TINYINT(1) NOT NULL,
    comparison_version        VARCHAR(32) NOT NULL,
    suggestion_source         VARCHAR(16) NOT NULL,
    created_at                DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_recite_records_public_id (public_id),
    UNIQUE KEY uk_recite_records_session (check_session_id),
    UNIQUE KEY uk_recite_records_idempotency (user_id, space_id, idempotency_key_hash),
    KEY idx_recite_record_user_space_time (user_id, space_id, created_at, id),
    KEY idx_recite_record_owner_article (user_id, space_id, article_id),
    CONSTRAINT fk_recite_records_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_recite_records_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_recite_records_owner_article
        FOREIGN KEY (user_id, space_id, article_id)
        REFERENCES recite_articles (user_id, space_id, id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_recite_records_accuracy
        CHECK (accuracy >= 0 AND accuracy <= 100),
    CONSTRAINT chk_recite_records_low_accuracy
        CHECK (low_accuracy IN (0, 1)),
    CONSTRAINT chk_recite_records_suggestion_source
        CHECK (suggestion_source IN ('RULE', 'SERVER_AI', 'HYBRID'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
