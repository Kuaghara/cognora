-- M2-01 initial ai_db schema.
-- Scope: assistant harness persistence only. No business_db tables are created here.
--
-- Rollback (only through an explicitly reviewed rollback procedure):
-- DROP TABLE assistant_memory, assistant_tool_invocations, assistant_run_transitions,
--   assistant_run_turns, assistant_messages, assistant_runs, assistant_conversations;
-- Then remove the matching schema_migrations row. DDL is auto-committing in MySQL,
-- so every statement below must remain safe to retry.

CREATE TABLE IF NOT EXISTS assistant_conversations (
    id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    space_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    title VARCHAR(255) NULL,
    lifecycle_status ENUM('ACTIVE', 'DELETED') NOT NULL DEFAULT 'ACTIVE',
    active_run_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    last_run_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    last_message_at DATETIME(6) NULL,
    last_summarized_message_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    summary_version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    summary_updated_at DATETIME(6) NULL,
    source_quick_session_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_conversation_user_lifecycle (user_id, lifecycle_status, last_message_at, id),
    KEY idx_conversation_user_space (user_id, space_id, last_message_at, id),
    UNIQUE KEY uk_conversation_quick_source (source_quick_session_id),
    UNIQUE KEY uk_conversation_active_run (active_run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Assistant conversations; status is derived from the active run';

CREATE TABLE IF NOT EXISTS assistant_runs (
    id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    conversation_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    origin_request_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    last_request_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    status ENUM(
        'RUNNING', 'WAITING_INPUT', 'WAITING_APPROVAL', 'INTERRUPTED',
        'RECOVERING', 'COMPLETED', 'CANCELLED', 'FAILED', 'EXPIRED'
    ) NOT NULL,
    state_version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    lease_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    lease_generation BIGINT UNSIGNED NOT NULL DEFAULT 0,
    checkpoint_json JSON NULL,
    waiting_kind ENUM('INPUT', 'APPROVAL') NULL,
    waiting_since DATETIME(6) NULL,
    waiting_deadline DATETIME(6) NULL,
    resume_count INT UNSIGNED NOT NULL DEFAULT 0,
    terminal_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    model VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    input_tokens BIGINT UNSIGNED NULL,
    output_tokens BIGINT UNSIGNED NULL,
    first_token_ms BIGINT UNSIGNED NULL,
    total_ms BIGINT UNSIGNED NULL,
    error_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    finished_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    KEY idx_run_conversation_time (conversation_id, created_at),
    KEY idx_run_user_status (user_id, status, created_at),
    KEY idx_run_waiting_deadline (status, waiting_deadline),
    UNIQUE KEY uk_run_origin_request (origin_request_id),
    CONSTRAINT fk_run_conversation
        FOREIGN KEY (conversation_id) REFERENCES assistant_conversations (id)
        ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='One Harness execution per user request or resume';

CREATE TABLE IF NOT EXISTS assistant_messages (
    id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    conversation_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    role VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    content LONGTEXT NOT NULL,
    content_json JSON NULL,
    run_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_message_conversation_time (conversation_id, created_at, id),
    KEY idx_message_user_time (user_id, created_at, id),
    KEY idx_message_run (run_id),
    CONSTRAINT fk_message_conversation
        FOREIGN KEY (conversation_id) REFERENCES assistant_conversations (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_message_run
        FOREIGN KEY (run_id) REFERENCES assistant_runs (id)
        ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Conversation messages paginated by conversation';

CREATE TABLE IF NOT EXISTS assistant_run_turns (
    id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    client_message_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    input_kind VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    lease_generation BIGINT UNSIGNED NOT NULL,
    state_version_before BIGINT UNSIGNED NOT NULL,
    state_version_after BIGINT UNSIGNED NULL,
    status VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    started_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    finished_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_run_turn_request (request_id),
    KEY idx_run_turn_run_time (run_id, started_at),
    KEY idx_run_turn_status (status, started_at),
    CONSTRAINT fk_run_turn_run
        FOREIGN KEY (run_id) REFERENCES assistant_runs (id)
        ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='One message/input/approval/recovery turn within a run';

CREATE TABLE IF NOT EXISTS assistant_run_transitions (
    id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    from_status VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    to_status VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    event_type VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    actor_type VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    actor_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    lease_generation BIGINT UNSIGNED NOT NULL DEFAULT 0,
    reason_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_run_transition_time (run_id, created_at, id),
    KEY idx_run_transition_status (to_status, created_at),
    CONSTRAINT fk_run_transition_run
        FOREIGN KEY (run_id) REFERENCES assistant_runs (id)
        ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Append-only audit of assistant run state transitions';

CREATE TABLE IF NOT EXISTS assistant_tool_invocations (
    id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    run_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tool_name VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    arguments_json JSON NOT NULL,
    args_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    result_json JSON NULL,
    lease_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    lease_generation BIGINT UNSIGNED NOT NULL,
    duration_ms BIGINT UNSIGNED NULL,
    idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_tool_run_time (run_id, created_at),
    KEY idx_tool_name_status (tool_name, status),
    CONSTRAINT fk_tool_invocation_run
        FOREIGN KEY (run_id) REFERENCES assistant_runs (id)
        ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Tool execution audit bound to a run lease generation';

CREATE TABLE IF NOT EXISTS assistant_memory (
    id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    space_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_conversation_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    memory_type VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    content_json JSON NOT NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_memory_user_space_type (user_id, space_id, memory_type, updated_at),
    KEY idx_memory_source_conversation (source_conversation_id),
    CONSTRAINT fk_memory_source_conversation
        FOREIGN KEY (source_conversation_id) REFERENCES assistant_conversations (id)
        ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Structured assistant memory with conversation-scoped deletion';