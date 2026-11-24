package database

import (
	"strings"
	"testing"

	embeddedmigrations "github.com/Kuaghara/complection/business-api/migrations"
)

func TestSplitSQLStatementsKeepsMigration0020StatementBoundaries(t *testing.T) {
	loaded, err := LoadMigrations(embeddedmigrations.Files)
	if err != nil {
		t.Fatalf("LoadMigrations() error = %v", err)
	}
	var sqlText string
	for _, migration := range loaded {
		if migration.Version == "0020_normalize_wrongbook_public_id.sql" {
			sqlText = migration.SQL
			break
		}
	}
	if sqlText == "" {
		t.Fatal("0020 migration not loaded")
	}
	statements, err := splitSQLStatements(sqlText)
	if err != nil {
		t.Fatalf("splitSQLStatements() error = %v", err)
	}
	if len(statements) < 20 {
		t.Fatalf("statement count = %d, want at least 20", len(statements))
	}
	for index, statement := range statements {
		if strings.Contains(statement, "SIGNAL") {
			t.Fatalf("statement %d uses unsupported prepared SIGNAL: %s", index, statement)
		}
	}
	joined := strings.Join(statements, "\n")
	for _, needle := range []string{
		"DROP TEMPORARY TABLE IF EXISTS _migration_0020_assert",
		"CREATE TEMPORARY TABLE _migration_0020_assert",
		"UPDATE wrong_book",
		"chk_wrong_public_id_canonical",
		"INSERT INTO _migration_0020_assert",
	} {
		if !strings.Contains(joined, needle) {
			t.Fatalf("split migration missing %q", needle)
		}
	}
}
