package database

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"strings"
	"testing"
	"testing/fstest"
	"time"

	embeddedmigrations "github.com/Kuaghara/complection/business-api/migrations"
)

func TestLoadMigrationsSortsAndChecksums(t *testing.T) {
	files := fstest.MapFS{
		"0002_second.sql": &fstest.MapFile{Data: []byte("SELECT 2;\n")},
		"README.md":       &fstest.MapFile{Data: []byte("ignored")},
		"0001_first.sql":  &fstest.MapFile{Data: []byte("SELECT 1;\n")},
	}

	loaded, err := LoadMigrations(files)
	if err != nil {
		t.Fatalf("LoadMigrations() error = %v", err)
	}
	if len(loaded) != 2 {
		t.Fatalf("LoadMigrations() count = %d, want 2", len(loaded))
	}
	if loaded[0].Version != "0001_first.sql" || loaded[1].Version != "0002_second.sql" {
		t.Fatalf("migration order = [%s, %s]", loaded[0].Version, loaded[1].Version)
	}
	if loaded[0].Checksum != checksumString("SELECT 1;\n") {
		t.Fatalf("checksum = %s", loaded[0].Checksum)
	}
}

func TestLoadMigrationsRejectsInvalidInputs(t *testing.T) {
	tests := []struct {
		name    string
		files   fstest.MapFS
		wantErr string
	}{
		{
			name: "duplicate version",
			files: fstest.MapFS{
				"0001_one.sql": &fstest.MapFile{Data: []byte("SELECT 1;")},
				"0001_two.sql": &fstest.MapFile{Data: []byte("SELECT 2;")},
			},
			wantErr: "is duplicated",
		},
		{
			name: "invalid filename",
			files: fstest.MapFS{
				"migration.sql": &fstest.MapFile{Data: []byte("SELECT 1;")},
			},
			wantErr: "must match",
		},
		{
			name: "empty sql",
			files: fstest.MapFS{
				"0001_empty.sql": &fstest.MapFile{Data: []byte(" \n")},
			},
			wantErr: "is empty",
		},
		{
			name:    "no migrations",
			files:   fstest.MapFS{"README.md": &fstest.MapFile{Data: []byte("none")}},
			wantErr: "no SQL migrations",
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			_, err := LoadMigrations(test.files)
			if err == nil || !strings.Contains(err.Error(), test.wantErr) {
				t.Fatalf("LoadMigrations() error = %v, want containing %q", err, test.wantErr)
			}
		})
	}
}

func TestLoadMigrationsNormalizesLineEndings(t *testing.T) {
	lf, err := LoadMigrations(fstest.MapFS{
		"0001_first.sql": &fstest.MapFile{Data: []byte("SELECT 1;\n")},
	})
	if err != nil {
		t.Fatalf("LF LoadMigrations() error = %v", err)
	}
	crlf, err := LoadMigrations(fstest.MapFS{
		"0001_first.sql": &fstest.MapFile{Data: []byte("SELECT 1;\r\n")},
	})
	if err != nil {
		t.Fatalf("CRLF LoadMigrations() error = %v", err)
	}
	if lf[0].Checksum != crlf[0].Checksum {
		t.Fatalf("checksums differ: LF=%s CRLF=%s", lf[0].Checksum, crlf[0].Checksum)
	}
	if crlf[0].SQL != "SELECT 1;\n" {
		t.Fatalf("normalized SQL = %q", crlf[0].SQL)
	}
}
func TestRunMigrationsAppliesOnceAndRejectsChecksumDrift(t *testing.T) {
	files := fstest.MapFS{
		"0001_first.sql":  &fstest.MapFile{Data: []byte("SELECT 1;")},
		"0002_second.sql": &fstest.MapFile{Data: []byte("SELECT 2;")},
	}
	loaded, err := LoadMigrations(files)
	if err != nil {
		t.Fatalf("LoadMigrations() error = %v", err)
	}
	store := newFakeMigrationStore()
	now := func() time.Time { return time.Date(2026, 11, 21, 12, 0, 0, 0, time.UTC) }

	first, err := runMigrations(context.Background(), loaded, store, now)
	if err != nil {
		t.Fatalf("first runMigrations() error = %v", err)
	}
	if len(first.Applied) != 2 || len(first.Skipped) != 0 {
		t.Fatalf("first report = %+v", first)
	}
	if store.applyCount != 2 {
		t.Fatalf("apply count = %d, want 2", store.applyCount)
	}

	second, err := runMigrations(context.Background(), loaded, store, now)
	if err != nil {
		t.Fatalf("second runMigrations() error = %v", err)
	}
	if len(second.Applied) != 0 || len(second.Skipped) != 2 {
		t.Fatalf("second report = %+v", second)
	}
	if store.applyCount != 2 {
		t.Fatalf("duplicate execution occurred: apply count = %d", store.applyCount)
	}

	drifted := append([]Migration(nil), loaded...)
	drifted[0].SQL = "SELECT 999;"
	drifted[0].Checksum = ""
	_, err = runMigrations(context.Background(), drifted, store, now)
	if err == nil || !strings.Contains(err.Error(), "checksum mismatch") {
		t.Fatalf("checksum drift error = %v", err)
	}
}

func TestRunMigrationsFailsClosed(t *testing.T) {
	migrations := []Migration{{Version: "0001_first.sql", SQL: "SELECT 1;"}}

	t.Run("missing applied migration", func(t *testing.T) {
		store := newFakeMigrationStore()
		store.applied["0009_missing.sql"] = AppliedMigration{
			Version:  "0009_missing.sql",
			Checksum: checksumString("SELECT 9;"),
		}
		_, err := runMigrations(context.Background(), migrations, store, time.Now)
		if err == nil || !strings.Contains(err.Error(), "is missing") {
			t.Fatalf("runMigrations() error = %v", err)
		}
	})

	t.Run("apply failure", func(t *testing.T) {
		store := newFakeMigrationStore()
		store.applyErr = errors.New("boom")
		_, err := runMigrations(context.Background(), migrations, store, time.Now)
		if err == nil || !strings.Contains(err.Error(), "apply migration") {
			t.Fatalf("runMigrations() error = %v", err)
		}
	})

	t.Run("invalid checksum supplied", func(t *testing.T) {
		store := newFakeMigrationStore()
		bad := []Migration{{Version: "0001_first.sql", SQL: "SELECT 1;", Checksum: strings.Repeat("0", 64)}}
		_, err := runMigrations(context.Background(), bad, store, time.Now)
		if err == nil || !strings.Contains(err.Error(), "checksum does not match") {
			t.Fatalf("runMigrations() error = %v", err)
		}
	})
}

func TestEmbeddedBusinessMigrations(t *testing.T) {
	loaded, err := LoadMigrations(embeddedmigrations.Files)
	if err != nil {
		t.Fatalf("LoadMigrations(embedded) error = %v", err)
	}
	wantVersions := []string{
		"0001_create_users.sql",
		"0002_create_learning_spaces.sql",
		"0003_create_refresh_tokens.sql",
		"0004_create_assistant_personas.sql",
		"0005_create_space_workspace_configs.sql",
		"0006_create_space_feature_data.sql",
		"0007_create_space_curated_content.sql",
		"0008_create_ws_tickets.sql",
		"0009_create_study_plans.sql",
		"0010_create_photo_records.sql",
		"0011_create_recite_schema.sql",
		"0012_create_wrongbook_recommendations_reports.sql",
		"0013_add_wrongbook_content_snapshot.sql",
		"0014_create_approval_grants.sql",
		"0015_create_run_leases.sql",
		"0016_create_recite_check_sessions.sql",
		"0017_create_reading_schema.sql",
		"0018_derive_wrongbook_public_id.sql",
		"0019_redact_photo_solve_snapshots.sql",
		"0020_normalize_wrongbook_public_id.sql",
		"0021_create_photo_reference_migration_exports.sql",
		"0022_add_plan_is_long_term.sql",
	}
	if len(loaded) != len(wantVersions) {
		t.Fatalf("embedded migration count = %d, want %d", len(loaded), len(wantVersions))
	}
	for index, want := range wantVersions {
		if loaded[index].Version != want {
			t.Fatalf("embedded migration[%d] = %s, want %s", index, loaded[index].Version, want)
		}
	}

	var schema strings.Builder
	for _, migration := range loaded {
		if strings.Contains(strings.ToUpper(migration.SQL), "DROP TABLE") {
			t.Fatalf("destructive DROP TABLE found in %s", migration.Version)
		}
		schema.WriteString(migration.SQL)
	}
	sqlText := schema.String()
	required := []string{
		"CREATE TABLE IF NOT EXISTS users",
		"CREATE TABLE IF NOT EXISTS learning_spaces",
		"CREATE TABLE IF NOT EXISTS refresh_tokens",
		"CREATE TABLE IF NOT EXISTS assistant_personas",
		"CREATE TABLE IF NOT EXISTS space_workspace_configs",
		"CREATE TABLE IF NOT EXISTS space_feature_data",
		"CREATE TABLE IF NOT EXISTS space_curated_content",
		"CREATE TABLE IF NOT EXISTS ws_tickets",
		"CHAR(26)",
		"uk_users_username",
		"uk_users_public_id",
		"uk_refresh_token_hash",
		"idx_refresh_user_device",
		"idx_refresh_family",
		"idx_refresh_expiry",
		"uk_spaces_user_id_id",
		"uk_spaces_one_active_per_user",
		"idx_spaces_user_active",
		"idx_spaces_user_updated",
		"idx_spaces_user_template",
		"uk_persona_user_space",
		"uk_workspace_user_space",
		"uk_feature_user_space_code",
		"idx_curated_space_enabled",
		"idx_curated_category_enabled",
		"uk_ws_ticket_hash",
		"idx_ws_ticket_user_space_expiry",
		"idx_ws_ticket_used",
		"CREATE TABLE IF NOT EXISTS run_leases",
		"idx_run_leases_active",
		"idx_run_leases_scope",
		"CREATE TABLE IF NOT EXISTS recite_check_sessions",
		"CREATE TABLE IF NOT EXISTS recite_check_transcripts",
		"CREATE TABLE IF NOT EXISTS recite_check_results",
		"idx_recite_check_sessions_owner_status",
		"chk_recite_check_sessions_status",
		"CREATE TABLE IF NOT EXISTS reading_materials",
		"CREATE TABLE IF NOT EXISTS reading_sections",
		"CREATE TABLE IF NOT EXISTS reading_progress",
		"uk_reading_material_source",
		"uk_reading_section_anchor",
		"ENUM('PHOTO', 'RECITE', 'MANUAL')",
		"chk_wrong_public_id",
		"chk_wrong_public_id_canonical",
		"DROP TEMPORARY TABLE IF EXISTS _migration_0020_assert",
		"CREATE TABLE IF NOT EXISTS photo_reference_migration_exports",
		"idx_photo_reference_migration_pending",
		"INSERT INTO _migration_0020_assert",
	}
	for _, fragment := range required {
		if !strings.Contains(sqlText, fragment) {
			t.Errorf("embedded schema missing %q", fragment)
		}
	}
}

type fakeMigrationStore struct {
	applied     map[string]AppliedMigration
	applyCount  int
	applyErr    error
	acquired    bool
	released    bool
	versioned   bool
	appliedTime time.Time
}

func newFakeMigrationStore() *fakeMigrationStore {
	return &fakeMigrationStore{applied: make(map[string]AppliedMigration)}
}

func (s *fakeMigrationStore) Acquire(context.Context) error {
	s.acquired = true
	return nil
}

func (s *fakeMigrationStore) Release(context.Context) error {
	s.released = true
	return nil
}

func (s *fakeMigrationStore) Close() error { return nil }

func (s *fakeMigrationStore) EnsureVersionTable(context.Context) error {
	s.versioned = true
	return nil
}

func (s *fakeMigrationStore) Applied(context.Context) (map[string]AppliedMigration, error) {
	copyOfApplied := make(map[string]AppliedMigration, len(s.applied))
	for version, record := range s.applied {
		copyOfApplied[version] = record
	}
	return copyOfApplied, nil
}

func (s *fakeMigrationStore) Apply(_ context.Context, migration Migration, appliedAt time.Time) error {
	if s.applyErr != nil {
		return s.applyErr
	}
	s.applyCount++
	s.appliedTime = appliedAt
	s.applied[migration.Version] = AppliedMigration{
		Version:  migration.Version,
		Checksum: migration.Checksum,
	}
	return nil
}

func checksumString(sql string) string {
	sum := sha256.Sum256([]byte(sql))
	return hex.EncodeToString(sum[:])
}
