package database

import (
	"bytes"
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"io/fs"
	"regexp"
	"sort"
	"strings"
	"time"

	embeddedmigrations "github.com/Kuaghara/complection/business-api/migrations"
)

const schemaLockName = "zhijian.business.schema_migrations"

var migrationFilePattern = regexp.MustCompile(`^(\d{4})_[a-z0-9]+(?:_[a-z0-9]+)*\.sql$`)

// Migration is one immutable, forward-only SQL file.
type Migration struct {
	Version  string
	SQL      string
	Checksum string
}

// AppliedMigration is the durable checksum record for one executed migration.
type AppliedMigration struct {
	Version  string
	Checksum string
}

// MigrationReport describes one runner invocation.
type MigrationReport struct {
	Applied []string
	Skipped []string
}

type migrationStore interface {
	Acquire(ctx context.Context) error
	Release(ctx context.Context) error
	Close() error
	EnsureVersionTable(ctx context.Context) error
	Applied(ctx context.Context) (map[string]AppliedMigration, error)
	Apply(ctx context.Context, migration Migration, appliedAt time.Time) error
}

// LoadMigrations reads, validates, checksums, and sorts SQL files by filename.
func LoadMigrations(fsys fs.FS) ([]Migration, error) {
	entries, err := fs.ReadDir(fsys, ".")
	if err != nil {
		return nil, fmt.Errorf("read migrations directory: %w", err)
	}

	loaded := make([]Migration, 0, len(entries))
	seenVersions := make(map[string]string)
	for _, entry := range entries {
		if entry.IsDir() || !strings.HasSuffix(entry.Name(), ".sql") {
			continue
		}
		name := entry.Name()
		match := migrationFilePattern.FindStringSubmatch(name)
		if match == nil {
			return nil, fmt.Errorf("migration filename %q must match NNNN_lower_snake_case.sql", name)
		}
		version := match[1]
		if previous, exists := seenVersions[version]; exists {
			return nil, fmt.Errorf("migration version %s is duplicated by %s and %s", version, previous, name)
		}
		seenVersions[version] = name

		content, err := fs.ReadFile(fsys, name)
		if err != nil {
			return nil, fmt.Errorf("read migration %s: %w", name, err)
		}
		content = normalizeSQLLineEndings(content)
		if len(strings.TrimSpace(string(content))) == 0 {
			return nil, fmt.Errorf("migration %s is empty", name)
		}
		sum := sha256.Sum256(content)
		loaded = append(loaded, Migration{
			Version:  name,
			SQL:      string(content),
			Checksum: hex.EncodeToString(sum[:]),
		})
	}
	if len(loaded) == 0 {
		return nil, errors.New("no SQL migrations found")
	}
	sortMigrations(loaded)
	return loaded, nil
}

// RunMigrations applies every embedded business_db migration that has not
// already been recorded in schema_migrations.
func RunMigrations(ctx context.Context, db *sql.DB) (report MigrationReport, err error) {
	loaded, err := LoadMigrations(embeddedmigrations.Files)
	if err != nil {
		return MigrationReport{}, err
	}
	store, err := newMySQLMigrationStore(ctx, db)
	if err != nil {
		return MigrationReport{}, err
	}
	defer func() {
		if closeErr := store.Close(); closeErr != nil {
			err = errors.Join(err, fmt.Errorf("close migration connection: %w", closeErr))
		}
	}()
	return runMigrations(ctx, loaded, store, time.Now)
}

func runMigrations(ctx context.Context, migrations []Migration, store migrationStore, now func() time.Time) (report MigrationReport, err error) {
	normalized, err := normalizeMigrations(migrations)
	if err != nil {
		return MigrationReport{}, err
	}

	if err := store.Acquire(ctx); err != nil {
		return MigrationReport{}, fmt.Errorf("acquire migration lock: %w", err)
	}
	defer func() {
		releaseCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		if releaseErr := store.Release(releaseCtx); releaseErr != nil {
			err = errors.Join(err, fmt.Errorf("release migration lock: %w", releaseErr))
		}
	}()

	if err := store.EnsureVersionTable(ctx); err != nil {
		return MigrationReport{}, fmt.Errorf("ensure schema_migrations: %w", err)
	}
	applied, err := store.Applied(ctx)
	if err != nil {
		return MigrationReport{}, fmt.Errorf("read applied migrations: %w", err)
	}

	byVersion := make(map[string]Migration, len(normalized))
	for _, migration := range normalized {
		byVersion[migration.Version] = migration
	}
	for version, record := range applied {
		migration, exists := byVersion[version]
		if !exists {
			return MigrationReport{}, fmt.Errorf("applied migration %s is missing from the embedded set", version)
		}
		if record.Checksum != migration.Checksum {
			return MigrationReport{}, fmt.Errorf(
				"migration checksum mismatch for %s: database=%s embedded=%s",
				version,
				record.Checksum,
				migration.Checksum,
			)
		}
	}

	for _, migration := range normalized {
		if _, exists := applied[migration.Version]; exists {
			report.Skipped = append(report.Skipped, migration.Version)
			continue
		}
		if err := store.Apply(ctx, migration, now().UTC()); err != nil {
			return report, fmt.Errorf("apply migration %s: %w", migration.Version, err)
		}
		applied[migration.Version] = AppliedMigration{Version: migration.Version, Checksum: migration.Checksum}
		report.Applied = append(report.Applied, migration.Version)
	}
	return report, nil
}

func normalizeMigrations(migrations []Migration) ([]Migration, error) {
	if len(migrations) == 0 {
		return nil, errors.New("no migrations supplied")
	}
	normalized := append([]Migration(nil), migrations...)
	sortMigrations(normalized)

	seenVersions := make(map[string]struct{}, len(normalized))
	for index := range normalized {
		migration := &normalized[index]
		if !migrationFilePattern.MatchString(migration.Version) {
			return nil, fmt.Errorf("migration version %q is invalid", migration.Version)
		}
		if _, exists := seenVersions[migration.Version]; exists {
			return nil, fmt.Errorf("migration version %s is duplicated", migration.Version)
		}
		seenVersions[migration.Version] = struct{}{}

		migration.SQL = string(normalizeSQLLineEndings([]byte(migration.SQL)))
		if strings.TrimSpace(migration.SQL) == "" {
			return nil, fmt.Errorf("migration %s is empty", migration.Version)
		}
		sum := sha256.Sum256([]byte(migration.SQL))
		checksum := hex.EncodeToString(sum[:])
		if migration.Checksum == "" {
			migration.Checksum = checksum
			continue
		}
		if migration.Checksum != checksum {
			return nil, fmt.Errorf("migration %s checksum does not match its SQL", migration.Version)
		}
	}
	return normalized, nil
}

func sortMigrations(migrations []Migration) {
	sort.Slice(migrations, func(i, j int) bool {
		return migrations[i].Version < migrations[j].Version
	})
}

func normalizeSQLLineEndings(content []byte) []byte {
	content = bytes.ReplaceAll(content, []byte("\r\n"), []byte("\n"))
	return bytes.ReplaceAll(content, []byte("\r"), []byte("\n"))
}
