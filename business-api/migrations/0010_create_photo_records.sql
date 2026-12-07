-- Photo solving and optional judging persist only long-lived business facts.
-- The AI-derived reference solution lives in ai-redis and must never be stored
-- in business_db.
CREATE TABLE IF NOT EXISTS problem_records (
    id                     BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id              CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id                BIGINT UNSIGNED NOT NULL,
    space_id               BIGINT UNSIGNED NOT NULL,
    mode                   VARCHAR(16) NOT NULL DEFAULT 'SOLVE',
    judge_session_id       CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NULL,
    raw_question_text      TEXT NULL,
    question_text          TEXT NOT NULL,
    answer_text            TEXT NOT NULL,
    correction_source      VARCHAR(32) NOT NULL DEFAULT 'NONE',
    correction_confidence  DECIMAL(4,3) NULL,
    is_correct             TINYINT(1) NULL,
    score                  SMALLINT UNSIGNED NULL,
    knowledge_tags_json    JSON NULL,
    result_source          VARCHAR(16) NOT NULL DEFAULT 'SERVER_AI',
    created_at             DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at             DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_problem_public_id (public_id),
    UNIQUE KEY uk_problem_owner_id (user_id, space_id, id),
    UNIQUE KEY uk_problem_judge_session (judge_session_id),
    KEY idx_problem_user_space_time (user_id, space_id, created_at, id),
    KEY idx_problem_user_space_mode_time (user_id, space_id, mode, created_at, id),
    KEY idx_problem_user_space_result (user_id, space_id, is_correct, created_at, id),
    KEY idx_problem_session (judge_session_id),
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
        CHECK (
            correction_confidence IS NULL
            OR (correction_confidence >= 0 AND correction_confidence <= 1)
        ),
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

-- A judge session is short-lived and references the already completed SOLVE
-- record. question_text is copied so judging does not depend on mutable client
-- state. The temporary reference solution remains exclusively in ai-redis.
CREATE TABLE IF NOT EXISTS photo_judge_sessions (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id         CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id           BIGINT UNSIGNED NOT NULL,
    space_id          BIGINT UNSIGNED NOT NULL,
    problem_record_id BIGINT UNSIGNED NOT NULL,
    question_text     TEXT NOT NULL,
    status            VARCHAR(16) NOT NULL DEFAULT 'SOLVING',
    expires_at        DATETIME(6) NOT NULL,
    created_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_judge_public_id (public_id),
    UNIQUE KEY uk_judge_problem_record (problem_record_id),
    UNIQUE KEY uk_judge_owner_id (user_id, space_id, id),
    KEY idx_judge_user_status_expiry (user_id, status, expires_at, id),
    KEY idx_judge_expiry (expires_at, status, id),
    CONSTRAINT fk_judge_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_judge_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_judge_problem_owner
        FOREIGN KEY (user_id, space_id, problem_record_id)
        REFERENCES problem_records (user_id, space_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_judge_status
        CHECK (status IN ('SOLVING', 'SOLVED', 'JUDGING', 'COMPLETED', 'FAILED', 'EXPIRED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Idempotency reservations are user-scoped. A NULL response_snapshot means the
-- first request is still executing; a non-NULL snapshot is replayed verbatim.
CREATE TABLE IF NOT EXISTS idempotency_keys (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id           BIGINT UNSIGNED NOT NULL,
    `key`             VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    method            VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    path              VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_hash      CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    response_snapshot JSON NULL,
    expires_at        DATETIME(6) NOT NULL,
    created_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_idempotency_user_key (user_id, `key`),
    KEY idx_idempotency_expiry (expires_at, id),
    CONSTRAINT fk_idempotency_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

