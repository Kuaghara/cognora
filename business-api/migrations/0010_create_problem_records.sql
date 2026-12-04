-- Photo solving and optional judging persist only long-lived facts (temporary references stay in Redis).
CREATE TABLE IF NOT EXISTS problem_records (
    id                    BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id             CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id               BIGINT UNSIGNED NOT NULL,
    space_id              BIGINT UNSIGNED NOT NULL,
    mode                  VARCHAR(16) NOT NULL DEFAULT 'SOLVE',
    judge_session_id      CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NULL,
    raw_question_text     TEXT NULL,
    question_text         TEXT NOT NULL,
    answer_text           TEXT NOT NULL,
    correction_source     VARCHAR(32) NOT NULL DEFAULT 'NONE',
    correction_confidence DECIMAL(4,3) NULL,
    is_correct            TINYINT(1) NULL,
    score                 SMALLINT UNSIGNED NULL,
    knowledge_tags_json   JSON NULL,
    result_source         VARCHAR(16) NOT NULL DEFAULT 'SERVER_AI',
    created_at            DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at            DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_problem_public_id (public_id),
    UNIQUE KEY uk_problem_owner_id (user_id, space_id, id),
    UNIQUE KEY uk_problem_judge_session (judge_session_id),
    KEY idx_problem_user_space_time (user_id, space_id, created_at, id),
    CONSTRAINT fk_problem_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_problem_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_problem_mode
        CHECK (mode IN ('SOLVE', 'JUDGE')),
    CONSTRAINT chk_problem_correction_source
        CHECK (correction_source IN ('NONE', 'EDGE_MODEL', 'SERVER_HARNESS')),
    CONSTRAINT chk_problem_correction_confidence
        CHECK (correction_confidence IS NULL OR (correction_confidence >= 0 AND correction_confidence <= 1)),
    CONSTRAINT chk_problem_result_source
        CHECK (result_source IN ('SERVER_AI', 'EDGE_MODEL', 'RULE')),
    CONSTRAINT chk_problem_is_correct
        CHECK (is_correct IS NULL OR is_correct IN (0, 1)),
    CONSTRAINT chk_problem_score
        CHECK (score IS NULL OR score <= 100),
    CONSTRAINT chk_problem_mode_result
        CHECK (
            (mode = 'SOLVE' AND is_correct IS NULL AND score IS NULL)
            OR
            (mode = 'JUDGE' AND is_correct IS NOT NULL AND score IS NOT NULL)
        )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
