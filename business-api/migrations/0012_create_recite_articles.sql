-- Recite articles are user- and space-scoped with soft deletion to preserve record history.
CREATE TABLE IF NOT EXISTS recite_articles (
    id                 BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id          CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id            BIGINT UNSIGNED NOT NULL,
    space_id           BIGINT UNSIGNED NOT NULL,
    title              VARCHAR(200) NOT NULL,
    content            LONGTEXT NOT NULL,
    source_type        VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    source_material_id CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NULL,
    source_section_id  CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NULL,
    is_builtin         TINYINT(1) NOT NULL DEFAULT 0,
    is_deleted         TINYINT(1) NOT NULL DEFAULT 0,
    created_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    deleted_at         DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_recite_article_public_id (public_id),
    UNIQUE KEY uk_recite_article_owner_id (user_id, space_id, id),
    KEY idx_recite_article_user_space (user_id, space_id, is_deleted, updated_at, id),
    CONSTRAINT fk_recite_articles_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_recite_articles_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_recite_articles_source_type
        CHECK (source_type IN ('MANUAL', 'MATERIAL')),
    CONSTRAINT chk_recite_articles_material_source
        CHECK (source_type <> 'MATERIAL' OR source_material_id IS NOT NULL),
    CONSTRAINT chk_recite_articles_builtin
        CHECK (is_builtin IN (0, 1)),
    CONSTRAINT chk_recite_articles_deleted
        CHECK (is_deleted IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
