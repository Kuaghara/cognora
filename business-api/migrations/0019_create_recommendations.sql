-- Space-scoped practice recommendations capped at 50 entries per space in application transactions.
CREATE TABLE IF NOT EXISTS recommendations (
    id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id           CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    group_id            CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id             BIGINT UNSIGNED NOT NULL,
    space_id            BIGINT UNSIGNED NOT NULL,
    knowledge_tag       VARCHAR(128) NOT NULL,
    knowledge_tags_json JSON NOT NULL,
    question            TEXT NOT NULL,
    answer_text         TEXT NOT NULL,
    reason              VARCHAR(1000) NOT NULL,
    priority            TINYINT UNSIGNED NOT NULL DEFAULT 3,
    source              ENUM('AI', 'RULE') NOT NULL DEFAULT 'AI',
    created_at          DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_recommend_public_id (public_id),
    KEY idx_recommend_user_space_priority (user_id, space_id, priority, created_at, id),
    CONSTRAINT fk_recommend_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_recommend_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_recommend_priority
        CHECK (priority BETWEEN 1 AND 5)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
