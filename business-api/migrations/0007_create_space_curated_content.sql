-- Curated content belongs to a learning space and optionally carries template_type metadata.
CREATE TABLE IF NOT EXISTS space_curated_content (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    space_id      BIGINT UNSIGNED NOT NULL,
    template_type VARCHAR(32) NULL,
    category      VARCHAR(64) NOT NULL,
    title         VARCHAR(200) NOT NULL,
    summary       VARCHAR(500) NULL,
    content       MEDIUMTEXT NOT NULL,
    tags_json     JSON NOT NULL,
    sort_order    INT NOT NULL DEFAULT 0,
    is_enabled    TINYINT(1) NOT NULL DEFAULT 1,
    created_at    DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at    DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_curated_space_enabled (space_id, is_enabled, sort_order, id),
    CONSTRAINT fk_curated_space
        FOREIGN KEY (space_id) REFERENCES learning_spaces (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_curated_is_enabled CHECK (is_enabled IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
