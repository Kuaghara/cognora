-- Conversation messages paginated by (created_at, id) cursor and linked to their producing run.
CREATE TABLE IF NOT EXISTS assistant_messages (
    id              VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    conversation_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id         BIGINT UNSIGNED NOT NULL,
    role            VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    content         LONGTEXT NOT NULL,
    content_json    JSON NULL,
    run_id          VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at      DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_message_conversation_time (conversation_id, created_at, id),
    KEY idx_message_user (user_id),
    KEY idx_message_run (run_id),
    CONSTRAINT fk_message_conversation
        FOREIGN KEY (conversation_id) REFERENCES assistant_conversations (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_message_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_message_run
        FOREIGN KEY (run_id) REFERENCES assistant_runs (id)
        ON DELETE SET NULL ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
