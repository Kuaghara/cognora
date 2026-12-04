-- Latest submitted ASR transcript attached 1:1 to a mutable recite check session.
CREATE TABLE IF NOT EXISTS recite_check_transcripts (
    session_id                BIGINT UNSIGNED NOT NULL,
    asr_text                  LONGTEXT NOT NULL,
    asr_confidence            DECIMAL(5,4) NOT NULL,
    low_confidence_words_json JSON NOT NULL,
    submitted_at              DATETIME(6) NOT NULL,
    updated_at                DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (session_id),
    CONSTRAINT fk_recite_check_transcripts_session
        FOREIGN KEY (session_id) REFERENCES recite_check_sessions (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_recite_check_transcripts_confidence
        CHECK (asr_confidence >= 0 AND asr_confidence <= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
