-- ============================================================
-- EduApp Full Init SQL (Schema + Seed Data)
-- Generated at: 2026-03-08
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
DROP TABLE IF EXISTS users;

SET FOREIGN_KEY_CHECKS = 1;

CREATE TABLE IF NOT EXISTS users
(
    id            BIGINT PRIMARY KEY,
    username      VARCHAR(64)  NOT NULL,
    password_hash VARCHAR(255) NULL,
    display_name  VARCHAR(64)  NULL,
    avatar_key    VARCHAR(64)  NOT NULL DEFAULT 'book',
    grade         VARCHAR(32)  NULL,
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    INDEX idx_users_username (username),
    INDEX idx_users_created_at (created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS problem_records
(
    id                  BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id             BIGINT      NOT NULL,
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
    INDEX idx_problem_records_created_at (created_at),
    INDEX idx_problem_records_user_created_at (user_id, created_at),
    CONSTRAINT fk_problem_records_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS recite_records
(
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id            BIGINT      NOT NULL,
    reference_text     TEXT        NOT NULL,
    recited_text       TEXT        NOT NULL,
    accuracy           DOUBLE      NOT NULL,
    missing_words_json TEXT        NOT NULL,
    wrong_words_json   TEXT        NOT NULL,
    suggestion         TEXT        NOT NULL,
    created_at         DATETIME(6) NOT NULL,
    INDEX idx_recite_records_user_id (user_id),
    INDEX idx_recite_records_created_at (created_at),
    INDEX idx_recite_records_user_created_at (user_id, created_at),
    CONSTRAINT fk_recite_records_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS recite_articles
(
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id      BIGINT       NOT NULL,
    title        VARCHAR(128) NOT NULL,
    content      TEXT         NOT NULL,
    source_label VARCHAR(32)  NOT NULL DEFAULT '自定义',
    is_builtin   TINYINT(1)   NOT NULL DEFAULT 0,
    is_deleted   TINYINT(1)   NOT NULL DEFAULT 0,
    created_at   DATETIME(6)  NOT NULL,
    updated_at   DATETIME(6)  NOT NULL,
    INDEX idx_recite_articles_user_id (user_id),
    INDEX idx_recite_articles_user_builtin (user_id, is_builtin),
    INDEX idx_recite_articles_user_created_at (user_id, created_at),
    CONSTRAINT fk_recite_articles_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS wrong_book
(
    id               BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id          BIGINT       NOT NULL,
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
    INDEX idx_wrong_book_knowledge_tag (knowledge_tag),
    INDEX idx_wrong_book_created_at (created_at),
    INDEX idx_wrong_book_user_updated_at (user_id, updated_at),
    CONSTRAINT fk_wrong_book_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS knowledge_tags
(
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
    CONSTRAINT fk_knowledge_tags_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS recommendations
(
    id            BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id       BIGINT      NOT NULL,
    question_text TEXT        NOT NULL,
    knowledge_tag VARCHAR(64) NOT NULL,
    reason        TEXT        NOT NULL,
    answer_text   TEXT        NULL,
    priority      INT         NOT NULL,
    created_at    DATETIME(6) NOT NULL,
    INDEX idx_recommendations_user_id (user_id),
    INDEX idx_recommendations_knowledge_tag (knowledge_tag),
    INDEX idx_recommendations_created_at (created_at),
    INDEX idx_recommendations_user_priority (user_id, priority),
    CONSTRAINT fk_recommendations_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS assistant_messages
(
    id         BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id    BIGINT      NOT NULL,
    role       VARCHAR(16) NOT NULL,
    content    TEXT        NOT NULL,
    created_at DATETIME(6) NOT NULL,
    INDEX idx_assistant_messages_user_id (user_id),
    INDEX idx_assistant_messages_created_at (created_at),
    INDEX idx_assistant_messages_user_created_at (user_id, created_at),
    CONSTRAINT fk_assistant_messages_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS study_reports
(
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
    CONSTRAINT fk_study_reports_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS study_plans
(
    id           BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id      BIGINT       NOT NULL,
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
    INDEX idx_study_plans_user_start_date (user_id, start_date),
    INDEX idx_study_plans_user_end_date (user_id, end_date),
    INDEX idx_study_plans_user_status (user_id, status),
    INDEX idx_study_plans_user_created_at (user_id, created_at),
    CONSTRAINT fk_study_plans_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

-- ============================================================
-- Seed Data
-- ============================================================

INSERT INTO users (id, username, password_hash, display_name, avatar_key, grade, created_at, updated_at)
VALUES
    (1, 'demo', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', '演示同学', 'book', '六年级', '2026-03-08 10:00:00.000000', '2026-03-08 10:00:00.000000'),
    (2, 'test', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', '测试同学', 'star', '初一', '2026-03-08 10:00:00.000000', '2026-03-08 10:00:00.000000');

INSERT INTO problem_records (id, user_id, question_text, ocr_text, standard_answer, is_correct, score, error_type, explanation, knowledge_tags_json, created_at)
VALUES
    (1, 2, '计算 25 + 17', '25+17', '42', 0, 40, 'CALCULATION', '进位计算出错。', '["加法","口算"]', '2026-03-08 10:10:00.000000'),
    (2, 2, '计算 9 × 8', '9x8', '72', 1, 100, 'NONE', '计算正确。', '["乘法"]', '2026-03-08 10:18:00.000000');

INSERT INTO recite_records (id, user_id, reference_text, recited_text, accuracy, missing_words_json, wrong_words_json, suggestion, created_at)
VALUES
    (1, 2, '床前明月光，疑是地上霜。', '床前明月光，疑是地上霜。', 1.0, '[]', '[]', '背诵流畅，继续保持。', '2026-03-08 10:30:00.000000'),
    (2, 2, '举头望明月，低头思故乡。', '举头看明月，低头思故乡。', 0.75, '["望"]', '["看"]', '注意“望/看”字词准确。', '2026-03-08 10:33:00.000000');

INSERT INTO recite_articles (id, user_id, title, content, source_label, is_builtin, is_deleted, created_at, updated_at)
VALUES
    (1, 2, '静夜思', '床前明月光，疑是地上霜。举头望明月，低头思故乡。', '教材', 0, 0, '2026-03-08 10:05:00.000000', '2026-03-08 10:05:00.000000'),
    (2, 2, '春晓', '春眠不觉晓，处处闻啼鸟。夜来风雨声，花落知多少。', '自定义', 0, 0, '2026-03-08 10:06:00.000000', '2026-03-08 10:06:00.000000');

INSERT INTO wrong_book (id, user_id, source_type, source_record_id, question_text, wrong_answer, correct_answer, knowledge_tag, priority, note, cleaned_by_ai, clean_confidence, error_count, created_at, updated_at)
VALUES
    (1, 2, 'photo', 1, '计算 25 + 17', '41', '42', '加法', 3, '进位要检查。', 1, 90, 2, '2026-03-08 10:20:00.000000', '2026-03-08 10:40:00.000000');

INSERT INTO knowledge_tags (id, user_id, knowledge_tag, mastery_level, wrong_count, created_at, updated_at)
VALUES
    (1, 2, '加法', 0.45, 2, '2026-03-08 10:20:00.000000', '2026-03-08 10:40:00.000000'),
    (2, 2, '乘法', 0.80, 0, '2026-03-08 10:20:00.000000', '2026-03-08 10:40:00.000000');

INSERT INTO recommendations (id, user_id, question_text, knowledge_tag, reason, answer_text, priority, created_at)
VALUES
    (1, 2, '计算 46 + 37', '加法', '你在加法进位上错误较多，建议强化练习。', '83', 4, '2026-03-08 10:45:00.000000'),
    (2, 2, '计算 18 + 27 + 15', '加法', '通过三数连加训练稳定进位。', '60', 3, '2026-03-08 10:46:00.000000');

INSERT INTO assistant_messages (id, user_id, role, content, created_at)
VALUES
    (1, 2, 'user', '我想提高加法速度。', '2026-03-08 11:00:00.000000'),
    (2, 2, 'assistant', '可以先做 20 道两位数进位加法，再做错题复盘。', '2026-03-08 11:00:05.000000'),
    (3, 2, 'user', '今天安排什么任务？', '2026-03-08 11:01:00.000000'),
    (4, 2, 'assistant', '建议先背诵 1 篇，再完成 2 道拍题与 1 道错题复习。', '2026-03-08 11:01:06.000000');

INSERT INTO study_reports (id, user_id, report_date, week_start, week_end, total_problems, correct_problems, total_recites, avg_recite_accuracy, created_at, updated_at)
VALUES
    (1, 2, '2026-03-08', '2026-03-02', '2026-03-08', 8, 6, 3, 0.86, '2026-03-08 11:10:00.000000', '2026-03-08 11:10:00.000000');

INSERT INTO study_plans (id, user_id, plan_type, title, start_date, end_date, is_long_term, status, source, created_at, updated_at)
VALUES
    (1, 2, 'RECITE', '背诵《静夜思》并完成检查', '2026-03-08', '2026-03-08', 0, 'PENDING', 'MANUAL', '2026-03-08 09:50:00.000000', '2026-03-08 09:50:00.000000'),
    (2, 2, 'PHOTO', '完成 3 道拍题判题', '2026-03-08', '2026-03-08', 0, 'PENDING', 'MANUAL', '2026-03-08 09:52:00.000000', '2026-03-08 09:52:00.000000'),
    (3, 2, 'REVIEW', '连续一周复习加法错题', '2026-03-08', '2026-03-14', 1, 'PENDING', 'MANUAL', '2026-03-08 09:55:00.000000', '2026-03-08 09:55:00.000000');
