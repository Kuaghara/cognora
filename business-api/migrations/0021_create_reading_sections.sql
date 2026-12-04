-- Sectioned read-only body chunks with stable anchors for pagination and quick-AI context.
CREATE TABLE IF NOT EXISTS reading_sections (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id     CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    material_id   BIGINT UNSIGNED NOT NULL,
    section_index INT UNSIGNED NOT NULL,
    page_no       INT UNSIGNED NOT NULL DEFAULT 1,
    title         VARCHAR(200) NOT NULL DEFAULT '',
    text          LONGTEXT NOT NULL,
    anchor        VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at    DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at    DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_reading_section_public_id (public_id),
    UNIQUE KEY uk_reading_section_order (material_id, section_index),
    UNIQUE KEY uk_reading_section_anchor (material_id, anchor),
    KEY idx_reading_section_page (material_id, page_no, section_index),
    CONSTRAINT fk_reading_section_material
        FOREIGN KEY (material_id) REFERENCES reading_materials (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_reading_section_index CHECK (section_index >= 0),
    CONSTRAINT chk_reading_section_page CHECK (page_no >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
