-- Structured assistant memory scoped to user and space with conversation cascade deletion.
CREATE TABLE IF NOT EXISTS assistant_memory (
    id                     VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id                BIGINT UNSIGNED NOT NULL,
    space_id               BIGINT UNSIGNED NOT NULL,
    source_conversation_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    memory_type            VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    content_json           JSON NOT NULL,
    updated_at             DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_memory_user_space_type (user_id, space_id, memory_type, updated_at),
    KEY idx_memory_source_conversation (source_conversation_id),
    CONSTRAINT fk_memory_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_memory_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_memory_source_conversation
        FOREIGN KEY (source_conversation_id) REFERENCES assistant_conversations (id)
        ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
