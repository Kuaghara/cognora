-- Per-user knowledge tags track mastery level and aggregated wrong-book counts.
CREATE TABLE IF NOT EXISTS knowledge_tags (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id       BIGINT UNSIGNED NOT NULL,
    knowledge_tag VARCHAR(128) NOT NULL,
    mastery_level TINYINT UNSIGNED NOT NULL DEFAULT 1,
    wrong_count   INT UNSIGNED NOT NULL DEFAULT 0,
    created_at    DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at    DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_user_name (user_id, knowledge_tag),
    CONSTRAINT fk_tag_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_tag_mastery
        CHECK (mastery_level BETWEEN 1 AND 5)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
