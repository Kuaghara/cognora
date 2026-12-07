-- Wrong-book entries keep an immutable content snapshot so later source edits
-- do not blank the user's review list. Each column is guarded because MySQL DDL
-- auto-commits and a failed migration must remain safe to retry.
SET @column_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wrong_book'
      AND COLUMN_NAME = 'question_text'
);
SET @statement = IF(
    @column_exists = 0,
    'ALTER TABLE wrong_book ADD COLUMN question_text TEXT NULL AFTER source_record_id',
    'SELECT 1'
);
PREPARE migration_statement FROM @statement;
EXECUTE migration_statement;
DEALLOCATE PREPARE migration_statement;

SET @column_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wrong_book'
      AND COLUMN_NAME = 'wrong_answer'
);
SET @statement = IF(
    @column_exists = 0,
    'ALTER TABLE wrong_book ADD COLUMN wrong_answer TEXT NULL AFTER question_text',
    'SELECT 1'
);
PREPARE migration_statement FROM @statement;
EXECUTE migration_statement;
DEALLOCATE PREPARE migration_statement;

SET @column_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wrong_book'
      AND COLUMN_NAME = 'correct_answer'
);
SET @statement = IF(
    @column_exists = 0,
    'ALTER TABLE wrong_book ADD COLUMN correct_answer TEXT NULL AFTER wrong_answer',
    'SELECT 1'
);
PREPARE migration_statement FROM @statement;
EXECUTE migration_statement;
DEALLOCATE PREPARE migration_statement;

SET @column_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wrong_book'
      AND COLUMN_NAME = 'note'
);
SET @statement = IF(
    @column_exists = 0,
    'ALTER TABLE wrong_book ADD COLUMN note VARCHAR(2000) NULL AFTER correct_answer',
    'SELECT 1'
);
PREPARE migration_statement FROM @statement;
EXECUTE migration_statement;
DEALLOCATE PREPARE migration_statement;
