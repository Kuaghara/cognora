-- Unconfirmed recite scoring result stored 1:1 until the user confirms into recite_records.
CREATE TABLE IF NOT EXISTS recite_check_results (
    session_id                BIGINT UNSIGNED NOT NULL,
    article_title             VARCHAR(200) NOT NULL,
    target_text               LONGTEXT NOT NULL,
    asr_text                  LONGTEXT NOT NULL,
    normalized_asr_text       LONGTEXT NOT NULL,
    asr_confidence            DECIMAL(5,4) NOT NULL,
    accuracy                  DECIMAL(5,2) NOT NULL,
    missing_words_json        JSON NOT NULL,
    wrong_words_json          JSON NOT NULL,
    low_confidence_words_json JSON NOT NULL,
    suggestion                TEXT NOT NULL,
    low_accuracy              TINYINT(1) NOT NULL,
    comparison_version        VARCHAR(32) NOT NULL,
    suggestion_source         VARCHAR(16) NOT NULL,
    finished_at               DATETIME(6) NOT NULL,
    PRIMARY KEY (session_id),
    CONSTRAINT fk_recite_check_results_session
        FOREIGN KEY (session_id) REFERENCES recite_check_sessions (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_recite_check_results_accuracy
        CHECK (accuracy >= 0 AND accuracy <= 100),
    CONSTRAINT chk_recite_check_results_low_accuracy
        CHECK (low_accuracy IN (0, 1)),
    CONSTRAINT chk_recite_check_results_suggestion_source
        CHECK (suggestion_source IN ('RULE', 'SERVER_AI', 'HYBRID'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
