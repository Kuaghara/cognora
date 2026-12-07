-- Wrong-book entries and per-user knowledge mastery summaries.
CREATE TABLE IF NOT EXISTS wrong_book (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id       CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id         BIGINT UNSIGNED NOT NULL,
    space_id        BIGINT UNSIGNED NOT NULL,
    item_id         VARCHAR(128) NOT NULL,
    knowledge_tag   VARCHAR(128) NOT NULL,
    source_type     ENUM('PHOTO', 'RECITE') NOT NULL,
    source_record_id VARCHAR(128) NOT NULL,
    priority        TINYINT UNSIGNED NOT NULL DEFAULT 3,
    error_count     INT UNSIGNED NOT NULL DEFAULT 1,
    is_deleted      TINYINT(1) NOT NULL DEFAULT 0,
    created_at      DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at      DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    deleted_at      DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_wrong_public_id (public_id),
    UNIQUE KEY uk_wrong_user_item (user_id, item_id),
    KEY idx_wrong_user_space_priority (user_id, space_id, priority, updated_at),
    KEY idx_wrong_user_source (user_id, source_type, error_count),
    KEY idx_wrong_user_tag (user_id, knowledge_tag),
    CONSTRAINT fk_wrong_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_wrong_user_space FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id) ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_wrong_priority CHECK (priority BETWEEN 1 AND 5),
    CONSTRAINT chk_wrong_deleted CHECK (is_deleted IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS knowledge_tags (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id        BIGINT UNSIGNED NOT NULL,
    knowledge_tag  VARCHAR(128) NOT NULL,
    mastery_level  TINYINT UNSIGNED NOT NULL DEFAULT 1,
    wrong_count    INT UNSIGNED NOT NULL DEFAULT 0,
    created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_user_name (user_id, knowledge_tag),
    KEY idx_tag_user_mastery (user_id, mastery_level),
    CONSTRAINT fk_tag_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_tag_mastery CHECK (mastery_level BETWEEN 1 AND 5)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Space-scoped generated practice recommendations, capped by application logic.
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
    KEY idx_recommend_user_space_priority (user_id, space_id, priority, created_at),
    KEY idx_recommend_user_space_tag (user_id, space_id, knowledge_tag),
    KEY idx_recommend_group (group_id),
    CONSTRAINT fk_recommend_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_recommend_user_space FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id) ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_recommend_priority CHECK (priority BETWEEN 1 AND 5)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Reserved weekly snapshots; reports are aggregated live unless this table is used.
CREATE TABLE IF NOT EXISTS study_reports (
    id                 BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id            BIGINT UNSIGNED NOT NULL,
    week_start         DATE NOT NULL,
    week_end           DATE NOT NULL,
    problem_count      INT UNSIGNED NOT NULL DEFAULT 0,
    correct_count      INT UNSIGNED NOT NULL DEFAULT 0,
    recite_count        INT UNSIGNED NOT NULL DEFAULT 0,
    average_accuracy   DECIMAL(5, 2) NOT NULL DEFAULT 0.00,
    stats_json         JSON NOT NULL,
    created_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_report_user_week (user_id, week_start),
    KEY idx_report_user_range (user_id, week_start, week_end),
    CONSTRAINT fk_report_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
