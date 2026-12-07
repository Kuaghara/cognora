-- Backfill the external wrong-book ID before narrowing the column. The fixed
-- four-digit segments support internal IDs 0..9999; larger IDs fail this
-- forward migration instead of silently producing an ambiguous identifier.
UPDATE wrong_book
SET public_id = CONCAT(
    LPAD(REVERSE(CAST(user_id AS CHAR)), 4, '0'),
    '_',
    LPAD(REVERSE(CAST(id AS CHAR)), 4, '0')
);

ALTER TABLE wrong_book
    MODIFY COLUMN public_id CHAR(9) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    MODIFY COLUMN source_type ENUM('PHOTO', 'RECITE', 'MANUAL') NOT NULL,
    ADD CONSTRAINT chk_wrong_public_id
        CHECK (public_id REGEXP '^[0-9]{4}_[0-9]{4}$');

-- Roll-forward only: widening the fixed segments requires a later migration
-- that rewrites public_id and replaces chk_wrong_public_id.
