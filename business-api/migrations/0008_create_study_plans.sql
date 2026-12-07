-- Learning plans are user- and space-scoped with soft deletion for audit consistency.
CREATE TABLE IF NOT EXISTS study_plans (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id    CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id      BIGINT UNSIGNED NOT NULL,
    space_id     BIGINT UNSIGNED NOT NULL,
    title        VARCHAR(200) NOT NULL,
    description  VARCHAR(2000) NOT NULL DEFAULT '',
    plan_type    VARCHAR(32) NOT NULL,
    start_date   DATE NOT NULL,
    end_date     DATE NOT NULL,
    status       VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    source       VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    is_long_term TINYINT(1) NOT NULL DEFAULT 0,
    is_deleted   TINYINT(1) NOT NULL DEFAULT 0,
    created_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    deleted_at   DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_plan_public_id (public_id),
    UNIQUE KEY uk_study_plans_owner_id (user_id, space_id, id),
    KEY idx_plan_user_space_range (user_id, space_id, is_deleted, start_date, end_date),
    KEY idx_plan_user_space_status (user_id, space_id, is_deleted, status, start_date),
    CONSTRAINT fk_study_plans_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_study_plans_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_study_plans_status
        CHECK (status IN ('PENDING', 'IN_PROGRESS', 'COMPLETED', 'OVERDUE')),
    CONSTRAINT chk_study_plans_source
        CHECK (source IN ('MANUAL', 'AI')),
    CONSTRAINT chk_study_plans_dates
        CHECK (start_date <= end_date),
    CONSTRAINT chk_study_plans_long_term
        CHECK (is_long_term IN (0, 1)),
    CONSTRAINT chk_study_plans_deleted
        CHECK (is_deleted IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
