-- Assistant runs track durable execution state, message idempotency, and token/cache metrics.
CREATE TABLE IF NOT EXISTS assistant_runs (
    id                VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    conversation_id   VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id           BIGINT UNSIGNED NOT NULL,
    origin_request_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    last_request_id   VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    client_message_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    status            ENUM(
        'RUNNING', 'WAITING_INPUT', 'WAITING_APPROVAL', 'INTERRUPTED',
        'RECOVERING', 'COMPLETED', 'CANCELLED', 'FAILED', 'EXPIRED'
    ) NOT NULL,
    state_version     BIGINT UNSIGNED NOT NULL DEFAULT 0,
    checkpoint_json   JSON NULL,
    waiting_kind      ENUM('INPUT', 'APPROVAL') NULL,
    waiting_since     DATETIME(6) NULL,
    waiting_deadline  DATETIME(6) NULL,
    resume_count      INT UNSIGNED NOT NULL DEFAULT 0,
    terminal_code     VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    model             VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    input_tokens      BIGINT UNSIGNED NULL,
    output_tokens     BIGINT UNSIGNED NULL,
    cache_hit_tokens  BIGINT UNSIGNED NULL,
    first_token_ms    BIGINT UNSIGNED NULL,
    total_ms          BIGINT UNSIGNED NULL,
    error_code        VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    finished_at       DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_run_origin_request (origin_request_id),
    UNIQUE KEY uk_run_conv_client_msg (conversation_id, client_message_id),
    KEY idx_run_user_status (user_id, status, created_at),
    KEY idx_run_waiting_deadline (status, waiting_deadline),
    CONSTRAINT fk_run_conversation
        FOREIGN KEY (conversation_id) REFERENCES assistant_conversations (id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_run_user
        FOREIGN KEY (user_id) REFERENCES users (id)
        ON DELETE CASCADE ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
