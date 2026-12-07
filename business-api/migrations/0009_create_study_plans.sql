-- Learning plans are user- and space-scoped. Deletion is soft so historical
-- tasks and audit fields remain available for recovery and consistency checks.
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
    is_deleted   TINYINT(1) NOT NULL DEFAULT 0,
    created_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    deleted_at   DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_study_plans_public_id (public_id),
    UNIQUE KEY uk_study_plans_owner_id (user_id, space_id, id),
    KEY idx_plan_user_space_range (user_id, space_id, start_date, end_date),
    KEY idx_plan_user_space_status (user_id, space_id, status, start_date),
    KEY idx_plan_user_space_updated (user_id, space_id, updated_at),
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
    CONSTRAINT chk_study_plans_deleted
        CHECK (is_deleted IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Daily tasks are attached to a study plan. The composite owner foreign key
-- prevents a task from combining a user/space that does not own its plan.
CREATE TABLE IF NOT EXISTS plan_tasks (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id    CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id      BIGINT UNSIGNED NOT NULL,
    space_id     BIGINT UNSIGNED NOT NULL,
    plan_id      BIGINT UNSIGNED NOT NULL,
    title        VARCHAR(200) NOT NULL,
    task_date    DATE NOT NULL,
    start_time   TIME NULL,
    end_time     TIME NULL,
    task_type    VARCHAR(32) NOT NULL DEFAULT 'STUDY',
    note         VARCHAR(1000) NOT NULL DEFAULT '',
    is_completed TINYINT(1) NOT NULL DEFAULT 0,
    created_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_plan_tasks_public_id (public_id),
    KEY idx_plan_tasks_user_space_date (user_id, space_id, task_date, start_time, id),
    KEY idx_plan_tasks_plan_date (user_id, space_id, plan_id, task_date, start_time, id),
    CONSTRAINT fk_plan_tasks_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_plan_tasks_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_plan_tasks_owner_plan
        FOREIGN KEY (user_id, space_id, plan_id) REFERENCES study_plans (user_id, space_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_plan_tasks_completed
        CHECK (is_completed IN (0, 1)),
    CONSTRAINT chk_plan_tasks_time_order
        CHECK (
            start_time IS NULL
            OR end_time IS NULL
            OR start_time < end_time
        )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;