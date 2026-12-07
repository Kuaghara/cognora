-- Per-user reading progress checkpoint for a materialized reading material.
CREATE TABLE IF NOT EXISTS reading_progress (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id     BIGINT UNSIGNED NOT NULL,
    material_id BIGINT UNSIGNED NOT NULL,
    section_id  BIGINT UNSIGNED NULL,
    anchor      VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    percent     DECIMAL(5,2) NOT NULL DEFAULT 0,
    updated_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_reading_progress_user_material (user_id, material_id),
    KEY idx_reading_progress_material (material_id),
    KEY idx_reading_progress_section (section_id),
    CONSTRAINT fk_reading_progress_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_reading_progress_material
        FOREIGN KEY (material_id) REFERENCES reading_materials (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_reading_progress_section
        FOREIGN KEY (section_id) REFERENCES reading_sections (id)
        ON DELETE SET NULL ON UPDATE RESTRICT,
    CONSTRAINT chk_reading_progress_percent
        CHECK (percent >= 0 AND percent <= 100)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
