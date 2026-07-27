-- ============================================================
-- 知间 (ZhiJian) Ktor 后端建表脚本
-- 与 Exposed Tables.kt 定义严格一致
-- 执行顺序: 先建表 → 再导入 seed.sql
-- ============================================================
SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

DROP TABLE IF EXISTS study_plans;
DROP TABLE IF EXISTS study_reports;
DROP TABLE IF EXISTS assistant_messages;
DROP TABLE IF EXISTS recommendations;
DROP TABLE IF EXISTS knowledge_tags;
DROP TABLE IF EXISTS wrong_book;
DROP TABLE IF EXISTS recite_articles;
DROP TABLE IF EXISTS recite_records;
DROP TABLE IF EXISTS problem_records;
DROP TABLE IF EXISTS space_curated_content;
DROP TABLE IF EXISTS space_feature_data;
DROP TABLE IF EXISTS space_workspace_configs;
DROP TABLE IF EXISTS assistant_personas;
DROP TABLE IF EXISTS learning_spaces;
DROP TABLE IF EXISTS users;

SET FOREIGN_KEY_CHECKS = 1;

-- ── 用户 ────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS users (
    id            BIGINT PRIMARY KEY,
    username      VARCHAR(64)   NOT NULL,
    password_hash VARCHAR(255)  NULL,
    display_name  VARCHAR(64)   NULL,
    avatar_key    VARCHAR(64)   NOT NULL DEFAULT 'book',
    grade         VARCHAR(32)   NULL,
    created_at    DATETIME(6)   NOT NULL,
    updated_at    DATETIME(6)   NOT NULL,
    INDEX idx_users_username (username),
    INDEX idx_users_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 学习空间 ────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS learning_spaces (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id     BIGINT        NOT NULL,
    name        VARCHAR(128)  NOT NULL,
    preset_type VARCHAR(16)   NOT NULL DEFAULT 'CUSTOM',
    goal        VARCHAR(255)  NULL,
    exam_date   DATE          NULL,
    is_active   TINYINT(1)    NOT NULL DEFAULT 0,
    is_deleted  TINYINT(1)    NOT NULL DEFAULT 0,
    created_at  DATETIME(6)   NOT NULL,
    updated_at  DATETIME(6)   NOT NULL,
    UNIQUE KEY uk_learning_spaces_user_name (user_id, name),
    INDEX idx_learning_spaces_user_active_deleted (user_id, is_active, is_deleted),
    INDEX idx_learning_spaces_user_created_at (user_id, created_at),
    INDEX idx_learning_spaces_user_updated_at (user_id, updated_at),
    INDEX idx_learning_spaces_user_preset_type (user_id, preset_type),
    CONSTRAINT fk_learning_spaces_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── AI 助教人设 ──────────────────────────────────────────
CREATE TABLE IF NOT EXISTS assistant_personas (
    id                   BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id              BIGINT       NOT NULL,
    space_id             BIGINT       NOT NULL,
    assistant_name       VARCHAR(64)  NOT NULL,
    assistant_avatar_key VARCHAR(64)  NOT NULL DEFAULT 'coach',
    assistant_bio        VARCHAR(200) NOT NULL DEFAULT '我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。',
    tone                 VARCHAR(32)  NOT NULL DEFAULT '鼓励型',
    response_style       VARCHAR(32)  NOT NULL DEFAULT '步骤清晰',
    proactive_plan       TINYINT(1)   NOT NULL DEFAULT 1,
    created_at           DATETIME(6)  NOT NULL,
    updated_at           DATETIME(6)  NOT NULL,
    UNIQUE KEY uk_assistant_personas_user_space (user_id, space_id),
    INDEX idx_assistant_personas_updated_at (updated_at),
    CONSTRAINT fk_assistant_personas_user  FOREIGN KEY (user_id)  REFERENCES users(id),
    CONSTRAINT fk_assistant_personas_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 空间工作区配置 ──────────────────────────────────────
CREATE TABLE IF NOT EXISTS space_workspace_configs (
    id                      BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id                 BIGINT      NOT NULL,
    space_id                BIGINT      NOT NULL,
    secondary_features_json TEXT        NOT NULL,
    created_at              DATETIME(6) NOT NULL,
    updated_at              DATETIME(6) NOT NULL,
    UNIQUE KEY uk_space_workspace_configs_user_space (user_id, space_id),
    INDEX idx_space_workspace_configs_updated_at (updated_at),
    CONSTRAINT fk_space_workspace_configs_user  FOREIGN KEY (user_id)  REFERENCES users(id),
    CONSTRAINT fk_space_workspace_configs_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 空间小功能数据 ──────────────────────────────────────
CREATE TABLE IF NOT EXISTS space_feature_data (
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id      BIGINT      NOT NULL,
    space_id     BIGINT      NOT NULL,
    feature_code VARCHAR(64) NOT NULL,
    payload_json TEXT        NOT NULL,
    created_at   DATETIME(6) NOT NULL,
    updated_at   DATETIME(6) NOT NULL,
    UNIQUE KEY uk_space_feature_data_user_space_feature (user_id, space_id, feature_code),
    INDEX idx_space_feature_data_feature_code (feature_code),
    INDEX idx_space_feature_data_updated_at (updated_at),
    CONSTRAINT fk_space_feature_data_user  FOREIGN KEY (user_id)  REFERENCES users(id),
    CONSTRAINT fk_space_feature_data_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 空间精选资料 ────────────────────────────────────────
CREATE TABLE IF NOT EXISTS space_curated_content (
    id         BIGINT PRIMARY KEY AUTO_INCREMENT,
    space_id   BIGINT       NOT NULL,
    category   VARCHAR(64)  NOT NULL,
    title      VARCHAR(200) NOT NULL,
    summary    VARCHAR(500) NULL,
    content    TEXT         NOT NULL,
    tags_json  TEXT         NOT NULL,
    sort_order INT          NOT NULL DEFAULT 0,
    is_enabled TINYINT(1)   NOT NULL DEFAULT 1,
    updated_at DATETIME(6)  NOT NULL,
    INDEX idx_space_curated_content_category (category),
    INDEX idx_space_curated_content_enabled (is_enabled),
    INDEX idx_space_curated_content_sort (sort_order),
    INDEX idx_space_curated_content_updated_at (updated_at),
    CONSTRAINT fk_space_curated_content_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 题目记录（拍照判题） ────────────────────────────────
CREATE TABLE IF NOT EXISTS problem_records (
    id                  BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id             BIGINT      NOT NULL,
    space_id            BIGINT      NULL,
    question_text       TEXT        NOT NULL,
    ocr_text            TEXT        NOT NULL,
    standard_answer     TEXT        NOT NULL,
    is_correct          TINYINT(1)  NOT NULL,
    score               INT         NOT NULL,
    error_type          VARCHAR(32) NOT NULL,
    explanation         TEXT        NOT NULL,
    knowledge_tags_json TEXT        NOT NULL,
    created_at          DATETIME(6) NOT NULL,
    INDEX idx_problem_records_user_id (user_id),
    INDEX idx_problem_records_space_id (space_id),
    INDEX idx_problem_records_created_at (created_at),
    INDEX idx_problem_records_user_space_created_at (user_id, space_id, created_at),
    CONSTRAINT fk_problem_records_user  FOREIGN KEY (user_id)  REFERENCES users(id),
    CONSTRAINT fk_problem_records_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 背诵记录 ────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS recite_records (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id            BIGINT      NOT NULL,
    space_id           BIGINT      NULL,
    reference_text     TEXT        NOT NULL,
    recited_text       TEXT        NOT NULL,
    accuracy           DOUBLE      NOT NULL,
    missing_words_json TEXT        NOT NULL,
    wrong_words_json   TEXT        NOT NULL,
    suggestion         TEXT        NOT NULL,
    created_at         DATETIME(6) NOT NULL,
    INDEX idx_recite_records_user_id (user_id),
    INDEX idx_recite_records_space_id (space_id),
    INDEX idx_recite_records_created_at (created_at),
    INDEX idx_recite_records_user_space_created_at (user_id, space_id, created_at),
    CONSTRAINT fk_recite_records_user  FOREIGN KEY (user_id)  REFERENCES users(id),
    CONSTRAINT fk_recite_records_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 背诵文章 ────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS recite_articles (
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id      BIGINT       NOT NULL,
    space_id     BIGINT       NULL,
    title        VARCHAR(128) NOT NULL,
    content      TEXT         NOT NULL,
    source_label VARCHAR(32)  NOT NULL DEFAULT '自定义',
    is_builtin   TINYINT(1)   NOT NULL DEFAULT 0,
    is_deleted   TINYINT(1)   NOT NULL DEFAULT 0,
    created_at   DATETIME(6)  NOT NULL,
    updated_at   DATETIME(6)  NOT NULL,
    INDEX idx_recite_articles_user_id (user_id),
    INDEX idx_recite_articles_space_id (space_id),
    INDEX idx_recite_articles_user_builtin (user_id, is_builtin),
    INDEX idx_recite_articles_user_space_builtin (user_id, space_id, is_builtin),
    INDEX idx_recite_articles_user_created_at (user_id, created_at),
    CONSTRAINT fk_recite_articles_user  FOREIGN KEY (user_id)  REFERENCES users(id),
    CONSTRAINT fk_recite_articles_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 错题本 ──────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS wrong_book (
    id               BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id          BIGINT       NOT NULL,
    space_id         BIGINT       NULL,
    source_type      VARCHAR(16)  NOT NULL,
    source_record_id BIGINT       NOT NULL,
    question_text    TEXT         NOT NULL,
    wrong_answer     TEXT         NOT NULL,
    correct_answer   TEXT         NOT NULL,
    knowledge_tag    VARCHAR(64)  NOT NULL,
    priority         INT          NOT NULL DEFAULT 3,
    note             VARCHAR(500) NULL,
    cleaned_by_ai    TINYINT(1)   NOT NULL DEFAULT 0,
    clean_confidence INT          NULL,
    error_count      INT          NOT NULL,
    created_at       DATETIME(6)  NOT NULL,
    updated_at       DATETIME(6)  NOT NULL,
    INDEX idx_wrong_book_user_id (user_id),
    INDEX idx_wrong_book_space_id (space_id),
    INDEX idx_wrong_book_knowledge_tag (knowledge_tag),
    INDEX idx_wrong_book_created_at (created_at),
    INDEX idx_wrong_book_user_space_updated_at (user_id, space_id, updated_at),
    CONSTRAINT fk_wrong_book_user  FOREIGN KEY (user_id)  REFERENCES users(id),
    CONSTRAINT fk_wrong_book_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 知识点标签 ──────────────────────────────────────────
CREATE TABLE IF NOT EXISTS knowledge_tags (
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id       BIGINT      NOT NULL,
    knowledge_tag VARCHAR(64) NOT NULL,
    mastery_level DOUBLE      NOT NULL,
    wrong_count   INT         NOT NULL,
    created_at    DATETIME(6) NOT NULL,
    updated_at    DATETIME(6) NOT NULL,
    UNIQUE KEY uk_user_knowledge_tag (user_id, knowledge_tag),
    INDEX idx_knowledge_tags_knowledge_tag (knowledge_tag),
    INDEX idx_knowledge_tags_created_at (created_at),
    CONSTRAINT fk_knowledge_tags_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 推荐题目 ────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS recommendations (
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id       BIGINT      NOT NULL,
    space_id      BIGINT      NULL,
    question_text TEXT        NOT NULL,
    knowledge_tag VARCHAR(64) NOT NULL,
    reason        TEXT        NOT NULL,
    answer_text   TEXT        NULL,
    priority      INT         NOT NULL,
    created_at    DATETIME(6) NOT NULL,
    INDEX idx_recommendations_user_id (user_id),
    INDEX idx_recommendations_space_id (space_id),
    INDEX idx_recommendations_knowledge_tag (knowledge_tag),
    INDEX idx_recommendations_created_at (created_at),
    INDEX idx_recommendations_user_space_priority (user_id, space_id, priority),
    CONSTRAINT fk_recommendations_user  FOREIGN KEY (user_id)  REFERENCES users(id),
    CONSTRAINT fk_recommendations_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── AI 助学团对话历史 ──────────────────────────────────
CREATE TABLE IF NOT EXISTS assistant_messages (
    id         BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id    BIGINT      NOT NULL,
    role       VARCHAR(16) NOT NULL,
    content    TEXT        NOT NULL,
    created_at DATETIME(6) NOT NULL,
    INDEX idx_assistant_messages_user_id (user_id),
    INDEX idx_assistant_messages_created_at (created_at),
    INDEX idx_assistant_messages_user_created_at (user_id, created_at),
    CONSTRAINT fk_assistant_messages_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 学习报告 ────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS study_reports (
    id                  BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id             BIGINT      NOT NULL,
    report_date         DATE        NOT NULL,
    week_start          DATE        NOT NULL,
    week_end            DATE        NOT NULL,
    total_problems      INT         NOT NULL,
    correct_problems    INT         NOT NULL,
    total_recites       INT         NOT NULL,
    avg_recite_accuracy DOUBLE      NOT NULL,
    created_at          DATETIME(6) NOT NULL,
    updated_at          DATETIME(6) NOT NULL,
    UNIQUE KEY uk_study_reports_user_date (user_id, report_date),
    INDEX idx_study_reports_created_at (created_at),
    CONSTRAINT fk_study_reports_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 学习计划 ────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS study_plans (
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id      BIGINT       NOT NULL,
    space_id     BIGINT       NULL,
    plan_type    VARCHAR(16)  NOT NULL,
    title        VARCHAR(200) NOT NULL,
    start_date   DATE         NOT NULL,
    end_date     DATE         NOT NULL,
    is_long_term TINYINT(1)   NOT NULL DEFAULT 0,
    status       VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    source       VARCHAR(16)  NOT NULL DEFAULT 'MANUAL',
    created_at   DATETIME(6)  NOT NULL,
    updated_at   DATETIME(6)  NOT NULL,
    INDEX idx_study_plans_user_id (user_id),
    INDEX idx_study_plans_space_id (space_id),
    INDEX idx_study_plans_user_space_start_date (user_id, space_id, start_date),
    INDEX idx_study_plans_user_space_end_date (user_id, space_id, end_date),
    INDEX idx_study_plans_user_space_status (user_id, space_id, status),
    INDEX idx_study_plans_user_space_created_at (user_id, space_id, created_at),
    CONSTRAINT fk_study_plans_user  FOREIGN KEY (user_id)  REFERENCES users(id),
    CONSTRAINT fk_study_plans_space FOREIGN KEY (space_id) REFERENCES learning_spaces(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
