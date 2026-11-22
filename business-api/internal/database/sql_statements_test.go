package database

import (
	"strings"
	"testing"
)

func TestSplitSQLStatements(t *testing.T) {
	sql := `
-- leading comment;
CREATE TABLE sample (
  id BIGINT,
  note VARCHAR(100) DEFAULT 'semi;colon'
);
# another comment;
INSERT INTO sample (note) VALUES ("hash#inside");
/* block; comment */
UPDATE sample SET note = ` + "`quoted;identifier`" + `;
`
	statements, err := splitSQLStatements(sql)
	if err != nil {
		t.Fatal(err)
	}
	if len(statements) != 3 {
		t.Fatalf("statement count = %d, want 3: %#v", len(statements), statements)
	}
	if !strings.Contains(statements[0], "'semi;colon'") {
		t.Fatalf("first statement lost quoted semicolon: %s", statements[0])
	}
	if !strings.Contains(statements[1], `"hash#inside"`) {
		t.Fatalf("second statement lost quoted hash: %s", statements[1])
	}
	if !strings.HasPrefix(statements[2], "UPDATE sample") {
		t.Fatalf("unexpected third statement: %s", statements[2])
	}
}

func TestSplitSQLStatementsRejectsUnterminatedInput(t *testing.T) {
	tests := []string{"SELECT 'unterminated", "SELECT 1 /* unterminated"}
	for _, input := range tests {
		if _, err := splitSQLStatements(input); err == nil {
			t.Fatalf("splitSQLStatements(%q) unexpectedly succeeded", input)
		}
	}
}
