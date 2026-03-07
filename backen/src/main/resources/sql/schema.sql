CREATE TABLE IF NOT EXISTS users
(
    id         BIGINT PRIMARY KEY,
    username   VARCHAR(64) NOT NULL,
    password_hash VARCHAR(255) NULL,
    display_name VARCHAR(64) NULL,
    grade      VARCHAR(32) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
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
    id             BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id        BIGINT      NOT NULL,
    title          VARCHAR(120) NOT NULL,
    content        TEXT        NOT NULL,
    source_label   VARCHAR(32) NOT NULL DEFAULT '自定义',
    is_builtin     TINYINT(1)  NOT NULL DEFAULT 0,
    created_at     DATETIME(6) NOT NULL,
    updated_at     DATETIME(6) NOT NULL,
    INDEX idx_recite_articles_user_id (user_id),
    INDEX idx_recite_articles_user_builtin (user_id, is_builtin),
    CONSTRAINT fk_recite_articles_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE IF NOT EXISTS wrong_book
(
    id               BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id          BIGINT      NOT NULL,
    source_type      VARCHAR(16) NOT NULL,
    source_record_id BIGINT      NOT NULL,
    question_text    TEXT        NOT NULL,
    wrong_answer     TEXT        NOT NULL,
    correct_answer   TEXT        NOT NULL,
    knowledge_tag    VARCHAR(64) NOT NULL,
    priority         INT         NOT NULL DEFAULT 3,
    note             VARCHAR(500) NULL,
    cleaned_by_ai    TINYINT(1)  NOT NULL DEFAULT 0,
    clean_confidence INT         NULL,
    error_count      INT         NOT NULL,
    created_at       DATETIME(6) NOT NULL,
    updated_at       DATETIME(6) NOT NULL,
    INDEX idx_wrong_book_user_id (user_id),
    INDEX idx_wrong_book_created_at (created_at),
    INDEX idx_wrong_book_knowledge_tag (knowledge_tag),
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
    priority      INT         NOT NULL,
    created_at    DATETIME(6) NOT NULL,
    INDEX idx_recommendations_user_id (user_id),
    INDEX idx_recommendations_knowledge_tag (knowledge_tag),
    INDEX idx_recommendations_created_at (created_at),
    INDEX idx_recommendations_user_priority (user_id, priority),
    CONSTRAINT fk_recommendations_user FOREIGN KEY (user_id) REFERENCES users (id)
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
