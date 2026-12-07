package database

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"
)

const createSchemaMigrationsTable = `
CREATE TABLE IF NOT EXISTS schema_migrations (
    version    VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    checksum   CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    applied_at DATETIME(6) NOT NULL,
    PRIMARY KEY (version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci`

type mysqlMigrationStore struct {
	conn *sql.Conn
}

func newMySQLMigrationStore(ctx context.Context, db *sql.DB) (*mysqlMigrationStore, error) {
	if db == nil {
		return nil, errors.New("business database is nil")
	}
	conn, err := db.Conn(ctx)
	if err != nil {
		return nil, fmt.Errorf("reserve migration connection: %w", err)
	}
	return &mysqlMigrationStore{conn: conn}, nil
}

func (s *mysqlMigrationStore) Acquire(ctx context.Context) error {
	var acquired sql.NullInt64
	if err := s.conn.QueryRowContext(ctx, "SELECT GET_LOCK(?, 30)", schemaLockName).Scan(&acquired); err != nil {
		return err
	}
	if !acquired.Valid || acquired.Int64 != 1 {
		return errors.New("migration advisory lock was not acquired")
	}
	return nil
}

func (s *mysqlMigrationStore) Release(ctx context.Context) error {
	var released sql.NullInt64
	if err := s.conn.QueryRowContext(ctx, "SELECT RELEASE_LOCK(?)", schemaLockName).Scan(&released); err != nil {
		return err
	}
	if !released.Valid || released.Int64 != 1 {
		return errors.New("migration advisory lock was not released")
	}
	return nil
}

func (s *mysqlMigrationStore) Close() error {
	return s.conn.Close()
}

func (s *mysqlMigrationStore) EnsureVersionTable(ctx context.Context) error {
	_, err := s.conn.ExecContext(ctx, createSchemaMigrationsTable)
	return err
}

func (s *mysqlMigrationStore) Applied(ctx context.Context) (map[string]AppliedMigration, error) {
	rows, err := s.conn.QueryContext(ctx, "SELECT version, checksum FROM schema_migrations ORDER BY version")
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	applied := make(map[string]AppliedMigration)
	for rows.Next() {
		var record AppliedMigration
		if err := rows.Scan(&record.Version, &record.Checksum); err != nil {
			return nil, err
		}
		applied[record.Version] = record
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	return applied, nil
}

func (s *mysqlMigrationStore) Apply(ctx context.Context, migration Migration, appliedAt time.Time) error {
	tx, err := s.conn.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()

	statements, err := splitSQLStatements(migration.SQL)
	if err != nil {
		return err
	}
	for _, statement := range statements {
		if _, err := tx.ExecContext(ctx, statement); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(
		ctx,
		"INSERT INTO schema_migrations (version, checksum, applied_at) VALUES (?, ?, ?)",
		migration.Version,
		migration.Checksum,
		appliedAt,
	); err != nil {
		return err
	}
	return tx.Commit()
}
