-- Recite checks are durable state machines: ACTIVE -> FINISHING -> FINISHED
-- -> CONFIRMED, with CANCELLED and EXPIRED as terminal branches. The article
-- title and body are snapshotted so later edits cannot change an in-flight
-- check.
CREATE TABLE IF NOT EXISTS recite_check_sessions (
    id                 BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    public_id          CHAR(26) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id            BIGINT UNSIGNED NOT NULL,
    space_id           BIGINT UNSIGNED NOT NULL,
    article_id         BIGINT UNSIGNED NOT NULL,
    status             VARCHAR(16) NOT NULL,
    article_title      VARCHAR(200) NOT NULL,
    target_text        LONGTEXT NOT NULL,
    started_at         DATETIME(6) NOT NULL,
    expires_at         DATETIME(6) NOT NULL,
    finish_started_at  DATETIME(6) NULL,
    finished_at        DATETIME(6) NULL,
    confirmed_at       DATETIME(6) NULL,
    cancelled_at       DATETIME(6) NULL,
    created_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_recite_check_sessions_public_id (public_id),
    UNIQUE KEY uk_recite_check_sessions_owner_id (user_id, space_id, id),
    KEY idx_recite_check_sessions_owner_status (user_id, space_id, status, expires_at),
    KEY idx_recite_check_sessions_article (article_id, created_at),
    CONSTRAINT fk_recite_check_sessions_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_recite_check_sessions_user_space
        FOREIGN KEY (user_id, space_id) REFERENCES learning_spaces (user_id, id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_recite_check_sessions_article
        FOREIGN KEY (user_id, space_id, article_id)
        REFERENCES recite_articles (user_id, space_id, id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_recite_check_sessions_status
        CHECK (status IN ('ACTIVE', 'FINISHING', 'FINISHED', 'CONFIRMED', 'CANCELLED', 'EXPIRED')),
    CONSTRAINT chk_recite_check_sessions_expiry
        CHECK (expires_at > started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- A transcript is the durable handoff from on-device or server ASR into the
-- business-owned deterministic scorer. One session keeps one latest transcript;
-- retries overwrite it only while the session is still mutable.
CREATE TABLE IF NOT EXISTS recite_check_transcripts (
    session_id              BIGINT UNSIGNED NOT NULL,
    asr_text                LONGTEXT NOT NULL,
    asr_confidence          DECIMAL(5,4) NOT NULL,
    low_confidence_words_json JSON NOT NULL,
    submitted_at            DATETIME(6) NOT NULL,
    updated_at              DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (session_id),
    CONSTRAINT fk_recite_check_transcripts_session
        FOREIGN KEY (session_id) REFERENCES recite_check_sessions (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT chk_recite_check_transcripts_confidence
        CHECK (asr_confidence >= 0 AND asr_confidence <= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- The unconfirmed result is durable so a different instance can continue after
-- the instance that finalized ASR exits. Confirmation copies this immutable
-- result into recite_records in the same transaction that advances the session
-- to CONFIRMED.
CREATE TABLE IF NOT EXISTS recite_check_results (
    session_id                 BIGINT UNSIGNED NOT NULL,
    article_title              VARCHAR(200) NOT NULL,
    target_text                LONGTEXT NOT NULL,
    asr_text                   LONGTEXT NOT NULL,
    normalized_asr_text        LONGTEXT NOT NULL,
    asr_confidence             DECIMAL(5,4) NOT NULL,
    accuracy                   DECIMAL(5,2) NOT NULL,
    missing_words_json         JSON NOT NULL,
    wrong_words_json           JSON NOT NULL,
    low_confidence_words_json  JSON NOT NULL,
    suggestion                 TEXT NOT NULL,
    low_accuracy               TINYINT(1) NOT NULL,
    comparison_version         VARCHAR(32) NOT NULL,
    suggestion_source          VARCHAR(16) NOT NULL,
    finished_at                DATETIME(6) NOT NULL,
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
