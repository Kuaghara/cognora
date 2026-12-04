-- A learning space owns at most one configurable assistant persona.
CREATE TABLE IF NOT EXISTS assistant_personas (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id        BIGINT UNSIGNED NOT NULL,
    space_id       BIGINT UNSIGNED NOT NULL,
    assistant_name VARCHAR(64) NOT NULL,
    avatar_key     VARCHAR(64) NOT NULL DEFAULT 'coach',
    bio            VARCHAR(500) NOT NULL DEFAULT '',
    created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_persona_user_space (user_id, space_id),
    CONSTRAINT fk_persona_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_persona_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
