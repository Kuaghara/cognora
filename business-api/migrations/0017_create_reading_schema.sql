-- Official reading materials are materialized from curated space content into
-- stable, sectioned rows. Imported-material workflows remain deferred.
CREATE TABLE IF NOT EXISTS reading_materials (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id    CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id      BIGINT UNSIGNED NOT NULL,
    space_id     BIGINT UNSIGNED NOT NULL,
    source_type  VARCHAR(16) NOT NULL DEFAULT 'OFFICIAL',
    source_ref   VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    title        VARCHAR(200) NOT NULL,
    summary      VARCHAR(500) NOT NULL DEFAULT '',
    content_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    parse_status VARCHAR(16) NOT NULL DEFAULT 'READY',
    version      INT UNSIGNED NOT NULL DEFAULT 1,
    created_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_reading_material_public_id (public_id),
    UNIQUE KEY uk_reading_material_source (user_id, space_id, source_ref),
    KEY idx_reading_material_owner_time (user_id, space_id, updated_at, id),
    CONSTRAINT fk_reading_material_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_reading_material_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_reading_material_source
        CHECK (source_type IN ('OFFICIAL', 'IMPORTED')),
    CONSTRAINT chk_reading_material_status
        CHECK (parse_status IN ('PENDING', 'PARSING', 'READY', 'FAILED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS reading_sections (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id      CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    material_id    BIGINT UNSIGNED NOT NULL,
    section_index  INT UNSIGNED NOT NULL,
    page_no        INT UNSIGNED NOT NULL DEFAULT 1,
    title          VARCHAR(200) NOT NULL DEFAULT '',
    text           LONGTEXT NOT NULL,
    anchor         VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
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
    KEY idx_reading_progress_user_time (user_id, updated_at),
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
