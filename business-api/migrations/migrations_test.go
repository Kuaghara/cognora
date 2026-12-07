package migrations

import (
	"fmt"
	"io/fs"
	"sort"
	"strings"
	"testing"
)

func TestMigrationFilesSequentialAndValid(t *testing.T) {
	entries, err := fs.Glob(Files, "*.sql")
	if err != nil {
		t.Fatalf("glob sql migrations: %v", err)
	}
	sort.Strings(entries)

	if len(entries) != 30 {
		t.Fatalf("migration count = %d, want 30: %v", len(entries), entries)
	}

	retired := []string{
		"approval_grants",
		"run_leases",
		"ws_tickets",
		"idempotency_keys",
		"photo_reference_migration_exports",
		"study_reports",
	}

	for idx, name := range entries {
		wantPrefix := fmt.Sprintf("%04d_create_", idx+1)
		if !strings.HasPrefix(name, wantPrefix) {
			t.Errorf("migration %q does not start with %q", name, wantPrefix)
		}
		raw, readErr := fs.ReadFile(Files, name)
		if readErr != nil {
			t.Fatalf("read %s: %v", name, readErr)
		}
		sql := string(raw)
		assertSingleCreateTable(t, name, sql)
		assertCharsetAndNoRetired(t, name, sql, retired)
	}
}

func assertSingleCreateTable(t *testing.T, name, sql string) {
	t.Helper()
	var body strings.Builder
	for _, line := range strings.Split(sql, "\n") {
		if strings.HasPrefix(strings.TrimSpace(line), "--") {
			continue
		}
		body.WriteString(line)
		body.WriteByte('\n')
	}
	stmt := body.String()
	if got := strings.Count(strings.ToUpper(stmt), "CREATE TABLE"); got != 1 {
		t.Errorf("%s: CREATE TABLE count = %d, want 1", name, got)
	}
	if got := strings.Count(stmt, ";"); got != 1 {
		t.Errorf("%s: semicolon count = %d, want 1 (single DDL per file)", name, got)
	}
}

func assertCharsetAndNoRetired(t *testing.T, name, sql string, retired []string) {
	t.Helper()
	const wantEngine = "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;"
	if !strings.Contains(sql, wantEngine) {
		t.Errorf("%s: missing expected InnoDB/utf8mb4_0900_ai_ci clause", name)
	}
	lower := strings.ToLower(sql)
	for _, table := range retired {
		if strings.Contains(lower, table) {
			t.Errorf("%s: contains retired table reference %q", name, table)
		}
	}
}

func TestAssistantPendingActionsContract(t *testing.T) {
	raw, err := fs.ReadFile(Files, "0029_create_assistant_pending_actions.sql")
	if err != nil {
		t.Fatalf("read assistant_pending_actions migration: %v", err)
	}
	sql := string(raw)
	required := []string{
		"PRIMARY KEY (run_id, sequence_no)",
		"payload_hash",
		"user_id        BIGINT UNSIGNED NOT NULL",
		"space_id       BIGINT UNSIGNED NOT NULL",
		"KEY idx_pending_status_expiry (status, expires_at)",
	}
	for _, snippet := range required {
		if !strings.Contains(sql, snippet) {
			t.Errorf("assistant_pending_actions missing %q", snippet)
		}
	}
}
