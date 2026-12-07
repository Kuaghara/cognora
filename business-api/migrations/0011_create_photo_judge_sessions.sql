-- Judge sessions track the 30-minute optional judging window for a solved problem record.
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
    KEY idx_judge_owner_problem (user_id, space_id, problem_record_id),
    KEY idx_judge_user_status_expiry (user_id, status, expires_at, id),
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
