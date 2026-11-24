-- Temporary reference content removed from business_db snapshots is archived
-- here only long enough to prove ai-redis restoration. This table is cleaned by
-- application startup after the corresponding reference has been persisted.
CREATE TABLE IF NOT EXISTS photo_reference_migration_exports (
    problem_record_id    CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    judge_session_id     CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_public_id       CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    space_public_id      CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    question_text        TEXT NOT NULL,
    answer_text          TEXT NOT NULL,
    analysis_text        TEXT NOT NULL,
    knowledge_tags_json  JSON NOT NULL,
    result_source        VARCHAR(16) NOT NULL,
    reference_expires_at DATETIME(6) NOT NULL,
    reference_restored_at DATETIME(6) NULL,
    created_at           DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (problem_record_id),
    UNIQUE KEY uk_photo_reference_migration_session (judge_session_id),
    KEY idx_photo_reference_migration_pending (reference_restored_at, reference_expires_at),
    CONSTRAINT chk_photo_reference_migration_source
        CHECK (result_source IN ('SERVER_AI', 'RULE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;