-- Idempotency key supplied by the client for one user message. Retrying the
-- same HTTP request must resolve to the original Run instead of invoking the
-- model again.
SET @column_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'assistant_runs'
      AND COLUMN_NAME = 'client_message_id'
);
SET @statement = IF(
    @column_exists = 0,
    'ALTER TABLE assistant_runs ADD COLUMN client_message_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER origin_request_id',
    'SELECT 1'
);
PREPARE migration_statement FROM @statement;
EXECUTE migration_statement;
DEALLOCATE PREPARE migration_statement;

SET @index_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'assistant_runs'
      AND INDEX_NAME = 'uk_run_conversation_client_message'
);
SET @statement = IF(
    @index_exists = 0,
    'ALTER TABLE assistant_runs ADD UNIQUE KEY uk_run_conversation_client_message (conversation_id, client_message_id)',
    'SELECT 1'
);
PREPARE migration_statement FROM @statement;
EXECUTE migration_statement;
DEALLOCATE PREPARE migration_statement;
