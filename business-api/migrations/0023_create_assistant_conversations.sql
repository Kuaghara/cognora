-- Assistant conversations in single-DB cognora, where active_run_id enforces single-active-run exclusivity.
CREATE TABLE IF NOT EXISTS assistant_conversations (
    id                         VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id                    BIGINT UNSIGNED NOT NULL,
    space_id                   BIGINT UNSIGNED NOT NULL,
    title                      VARCHAR(255) NULL,
    lifecycle_status           ENUM('ACTIVE', 'DELETED') NOT NULL DEFAULT 'ACTIVE',
    active_run_id              VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    last_run_id                VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    last_message_at            DATETIME(6) NULL,
    summary_text               MEDIUMTEXT NULL,
    last_summarized_message_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    summary_version            BIGINT UNSIGNED NOT NULL DEFAULT 0,
    summary_updated_at         DATETIME(6) NULL,
    created_at                 DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at                 DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_conversation_active_run (active_run_id),
    KEY idx_conversation_user_lifecycle (user_id, lifecycle_status, last_message_at, id),
    KEY idx_conversation_user_space (user_id, space_id, lifecycle_status, last_message_at, id),
    CONSTRAINT fk_conversation_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_conversation_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
