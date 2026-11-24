-- Repair wrong-book external IDs without changing the immutable, already-applied
-- 0018 migration. The migration runner verifies historical checksums before it
-- applies any later migration, so 0018 must remain byte-for-byte unchanged.
--
-- Canonical format: user_id and wrong_book.id each left-padded to four decimal
-- digits, joined by "_", for example user_id=12, wrong_book.id=13 => "0012_0013".
-- IDs outside 0..9999 are rejected explicitly before any rewrite.

DROP TEMPORARY TABLE IF EXISTS _migration_0020_assert;
CREATE TEMPORARY TABLE _migration_0020_assert (
    ok TINYINT NOT NULL CHECK (ok = 1)
);

-- Preflight: reject out-of-range internal IDs.
SET @migration_0020_out_of_range = (
    SELECT COUNT(*)
    FROM wrong_book
    WHERE user_id > 9999 OR id > 9999
);
INSERT INTO _migration_0020_assert (ok)
SELECT 0 FROM DUAL WHERE @migration_0020_out_of_range > 0;

-- Preflight: reject duplicate canonical IDs before touching the unique key.
SET @migration_0020_duplicate_count = (
    SELECT COUNT(*)
    FROM (
        SELECT CONCAT(LPAD(user_id, 4, '0'), '_', LPAD(id, 4, '0')) AS canonical_public_id
        FROM wrong_book
        WHERE user_id <= 9999 AND id <= 9999
        GROUP BY canonical_public_id
        HAVING COUNT(*) > 1
    ) AS duplicate_public_ids
);
INSERT INTO _migration_0020_assert (ok)
SELECT 0 FROM DUAL WHERE @migration_0020_duplicate_count > 0;

-- Normalize all rows to the canonical decimal representation.
UPDATE wrong_book
SET public_id = CONCAT(LPAD(user_id, 4, '0'), '_', LPAD(id, 4, '0'));

-- The column definition is guarded so a retry is safe after partial DDL.
SET @migration_0020_statement = IF(
    (
        SELECT COUNT(*)
        FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'wrong_book'
          AND COLUMN_NAME = 'public_id'
          AND CHARACTER_SET_NAME = 'ascii'
          AND COLLATION_NAME = 'ascii_bin'
          AND CHARACTER_MAXIMUM_LENGTH = 9
          AND IS_NULLABLE = 'NO'
    ) = 1,
    'DO 0',
    'ALTER TABLE wrong_book MODIFY COLUMN public_id CHAR(9) CHARACTER SET ascii COLLATE ascii_bin NOT NULL'
);
PREPARE migration_0020_ddl FROM @migration_0020_statement;
EXECUTE migration_0020_ddl;
DEALLOCATE PREPARE migration_0020_ddl;

-- Keep the global uniqueness invariant required by all lookup paths.
SET @migration_0020_statement = IF(
    (
        SELECT COUNT(*)
        FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'wrong_book'
          AND INDEX_NAME = 'uk_wrong_public_id'
          AND NON_UNIQUE = 0
          AND COLUMN_NAME = 'public_id'
          AND SEQ_IN_INDEX = 1
    ) = 1,
    'DO 0',
    'ALTER TABLE wrong_book ADD UNIQUE KEY uk_wrong_public_id (public_id)'
);
PREPARE migration_0020_ddl FROM @migration_0020_statement;
EXECUTE migration_0020_ddl;
DEALLOCATE PREPARE migration_0020_ddl;

-- Add a strict format check under a new name so an older or partial constraint
-- definition cannot block the repair.
SET @migration_0020_statement = IF(
    (
        SELECT COUNT(*)
        FROM information_schema.TABLE_CONSTRAINTS
        WHERE CONSTRAINT_SCHEMA = DATABASE()
          AND TABLE_NAME = 'wrong_book'
          AND CONSTRAINT_NAME = 'chk_wrong_public_id_canonical'
          AND CONSTRAINT_TYPE = 'CHECK'
    ) = 1,
    'DO 0',
    'ALTER TABLE wrong_book ADD CONSTRAINT chk_wrong_public_id_canonical CHECK (public_id REGEXP ''^[0-9]{4}_[0-9]{4}$'')'
);
PREPARE migration_0020_ddl FROM @migration_0020_statement;
EXECUTE migration_0020_ddl;
DEALLOCATE PREPARE migration_0020_ddl;

-- Post-assertions fail the migration if the canonical invariant is not true.
SET @migration_0020_invalid_count = (
    SELECT COUNT(*)
    FROM wrong_book
    WHERE user_id > 9999
       OR id > 9999
       OR public_id <> CONCAT(LPAD(user_id, 4, '0'), '_', LPAD(id, 4, '0'))
       OR public_id NOT REGEXP '^[0-9]{4}_[0-9]{4}$'
);
INSERT INTO _migration_0020_assert (ok)
SELECT 0 FROM DUAL WHERE @migration_0020_invalid_count > 0;

SET @migration_0020_duplicate_count = (
    SELECT COUNT(*)
    FROM (
        SELECT public_id
        FROM wrong_book
        GROUP BY public_id
        HAVING COUNT(*) > 1
    ) AS duplicate_public_ids
);
INSERT INTO _migration_0020_assert (ok)
SELECT 0 FROM DUAL WHERE @migration_0020_duplicate_count > 0;

DROP TEMPORARY TABLE _migration_0020_assert;

