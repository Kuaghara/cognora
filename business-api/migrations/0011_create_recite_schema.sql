-- Recite articles are user- and space-scoped. User deletion is soft so low-score
-- records can still reference the original article and preserve audit history.
CREATE TABLE IF NOT EXISTS recite_articles (
    id                 BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id          CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id            BIGINT UNSIGNED NOT NULL,
    space_id           BIGINT UNSIGNED NOT NULL,
    title              VARCHAR(200) NOT NULL,
    content            LONGTEXT NOT NULL,
    source_type        VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    source_material_id CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NULL,
    source_section_id  CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NULL,
    is_builtin         TINYINT(1) NOT NULL DEFAULT 0,
    is_deleted         TINYINT(1) NOT NULL DEFAULT 0,
    created_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    deleted_at         DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_recite_articles_public_id (public_id),
    UNIQUE KEY uk_recite_articles_owner_id (user_id, space_id, id),
    KEY idx_recite_article_user_space (user_id, space_id, is_deleted, updated_at),
    KEY idx_recite_article_source (source_material_id, source_section_id),
    CONSTRAINT fk_recite_articles_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_recite_articles_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_recite_articles_source_type
        CHECK (source_type IN ('MANUAL', 'MATERIAL')),
    CONSTRAINT chk_recite_articles_material_source
        CHECK (source_type <> 'MATERIAL' OR source_material_id IS NOT NULL),
    CONSTRAINT chk_recite_articles_builtin
        CHECK (is_builtin IN (0, 1)),
    CONSTRAINT chk_recite_articles_deleted
        CHECK (is_deleted IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- A recite record is created only after the user confirms the deterministic
-- review result. The deterministic accuracy is persisted verbatim; AI review
-- can add a suggestion but never replace this score.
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
    KEY idx_recite_record_article_time (user_id, space_id, article_id, created_at, id),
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