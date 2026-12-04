-- Daily tasks belong to a study plan and retain legacy + contract fields for compatibility.
CREATE TABLE IF NOT EXISTS plan_tasks (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id        CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id          BIGINT UNSIGNED NOT NULL,
    space_id         BIGINT UNSIGNED NOT NULL,
    plan_id          BIGINT UNSIGNED NOT NULL,
    title            VARCHAR(200) NOT NULL,
    task_date        DATE NOT NULL,
    start_time       TIME NULL,
    end_time         TIME NULL,
    duration_minutes INT UNSIGNED NULL,
    task_type        VARCHAR(32) NOT NULL DEFAULT 'STUDY',
    note             VARCHAR(1000) NOT NULL DEFAULT '',
    status           VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    is_completed     TINYINT(1) NOT NULL DEFAULT 0,
    is_deleted       TINYINT(1) NOT NULL DEFAULT 0,
    created_at       DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at       DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    deleted_at       DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_public_id (public_id),
    KEY idx_task_plan_date (user_id, space_id, plan_id, task_date, start_time, id),
    KEY idx_task_user_space_date (user_id, space_id, is_deleted, task_date, start_time, id),
    CONSTRAINT fk_plan_tasks_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_plan_tasks_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_plan_tasks_owner_plan
        FOREIGN KEY (user_id, space_id, plan_id) REFERENCES study_plans (user_id, space_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_plan_tasks_status
        CHECK (status IN ('PENDING', 'IN_PROGRESS', 'COMPLETED', 'OVERDUE')),
    CONSTRAINT chk_plan_tasks_completed
        CHECK (is_completed IN (0, 1)),
    CONSTRAINT chk_plan_tasks_deleted
        CHECK (is_deleted IN (0, 1)),
    CONSTRAINT chk_plan_tasks_time_order
        CHECK (start_time IS NULL OR end_time IS NULL OR start_time < end_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
