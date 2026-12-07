-- Wrong-book entries store immutable content snapshots and canonical 4+4 decimal public IDs.
CREATE TABLE IF NOT EXISTS wrong_book (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id        CHAR(9) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id          BIGINT UNSIGNED NOT NULL,
    space_id         BIGINT UNSIGNED NOT NULL,
    item_id          VARCHAR(128) NOT NULL,
    knowledge_tag    VARCHAR(128) NOT NULL,
    source_type      ENUM('PHOTO', 'RECITE', 'MANUAL') NOT NULL,
    source_record_id VARCHAR(128) NOT NULL,
    question_text    TEXT NULL,
    wrong_answer     TEXT NULL,
    correct_answer   TEXT NULL,
    note             VARCHAR(2000) NULL,
    priority         TINYINT UNSIGNED NOT NULL DEFAULT 3,
    error_count      INT UNSIGNED NOT NULL DEFAULT 1,
    is_deleted       TINYINT(1) NOT NULL DEFAULT 0,
    created_at       DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at       DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    deleted_at       DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_wrong_public_id (public_id),
    UNIQUE KEY uk_wrong_user_item (user_id, item_id),
    KEY idx_wrong_user_space_priority (user_id, space_id, is_deleted, priority, updated_at, id),
    KEY idx_wrong_user_space_tag (user_id, space_id, is_deleted, knowledge_tag, priority, updated_at, id),
    CONSTRAINT fk_wrong_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_wrong_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_wrong_public_id
        CHECK (public_id REGEXP '^[0-9]{4}_[0-9]{4}$'),
    CONSTRAINT chk_wrong_priority
        CHECK (priority BETWEEN 1 AND 5),
    CONSTRAINT chk_wrong_deleted
        CHECK (is_deleted IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
