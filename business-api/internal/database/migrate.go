package database

import (
	"context"
	"errors"
	"fmt"
	"io/fs"
	"sort"
	"strings"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

const createMigrationsTableSQL = `
CREATE TABLE IF NOT EXISTS schema_migrations (
    filename   VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    checksum   CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    applied_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (filename)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci`

// Migrate 按文件名升序执行嵌入式单库迁移，并校验已执行脚本的 SHA-256 校验和。
func Migrate(ctx context.Context, db *sqlx.DB, files fs.FS) (int, error) {
	if db == nil {
		return 0, errors.New("database is nil")
	}
	if files == nil {
		return 0, errors.New("migrations filesystem is nil")
	}
	if _, err := db.ExecContext(ctx, createMigrationsTableSQL); err != nil {
		return 0, fmt.Errorf("create schema_migrations: %w", err)
	}

	applied, err := loadApplied(ctx, db)
	if err != nil {
		return 0, err
	}
	names, err := fs.Glob(files, "*.sql")
	if err != nil {
		return 0, fmt.Errorf("glob migrations: %w", err)
	}
	sort.Strings(names)

	count := 0
	for _, name := range names {
		raw, readErr := fs.ReadFile(files, name)
		if readErr != nil {
			return count, fmt.Errorf("read migration %s: %w", name, readErr)
		}
		checksum := cognorautil.SHA256Hex(string(raw))
		if existing, ok := applied[name]; ok {
			if existing != checksum {
				return count, fmt.Errorf(
					"migration %s checksum mismatch: got %s, recorded %s",
					name,
					checksum,
					existing,
				)
			}
			continue
		}
		stmt, parseErr := extractSingleDDL(name, string(raw))
		if parseErr != nil {
			return count, parseErr
		}
		if _, execErr := db.ExecContext(ctx, stmt); execErr != nil {
			return count, fmt.Errorf("apply migration %s: %w", name, execErr)
		}
		if _, recErr := db.ExecContext(
			ctx,
			"INSERT INTO schema_migrations (filename, checksum) VALUES (?, ?)",
			name,
			checksum,
		); recErr != nil {
			return count, fmt.Errorf("record migration %s: %w", name, recErr)
		}
		count++
	}
	return count, nil
}

func loadApplied(ctx context.Context, db *sqlx.DB) (map[string]string, error) {
	rows, err := db.QueryContext(
		ctx,
		"SELECT filename, checksum FROM schema_migrations ORDER BY filename ASC LIMIT 10000",
	)
	if err != nil {
		return nil, fmt.Errorf("load applied migrations: %w", err)
	}
	defer rows.Close()

	applied := make(map[string]string)
	for rows.Next() {
		var name, sum string
		if scanErr := rows.Scan(&name, &sum); scanErr != nil {
			return nil, fmt.Errorf("scan schema_migrations: %w", scanErr)
		}
		applied[name] = sum
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate schema_migrations: %w", err)
	}
	return applied, nil
}

// extractSingleDDL 去除注释行并校验单文件仅包含一条 DDL 语句，避免依赖 multiStatements=true。
func extractSingleDDL(name, raw string) (string, error) {
	var buf strings.Builder
	for _, line := range strings.Split(raw, "\n") {
		trimmed := strings.TrimSpace(line)
		if trimmed == "" || strings.HasPrefix(trimmed, "--") || strings.HasPrefix(trimmed, "#") {
			continue
		}
		buf.WriteString(line)
		buf.WriteByte('\n')
	}
	body := strings.TrimSpace(buf.String())
	if body == "" {
		return "", fmt.Errorf("migration %s is empty", name)
	}
	parts := splitBySemicolon(body)
	if len(parts) != 1 {
		return "", fmt.Errorf("migration %s has %d statements, want exactly 1", name, len(parts))
	}
	return parts[0], nil
}

func splitBySemicolon(sql string) []string {
	var (
		out   []string
		buf   strings.Builder
		quote byte
	)
	for i := 0; i < len(sql); i++ {
		ch := sql[i]
		if quote != 0 {
			buf.WriteByte(ch)
			if ch == '\\' && i+1 < len(sql) {
				i++
				buf.WriteByte(sql[i])
				continue
			}
			if ch == quote {
				quote = 0
			}
			continue
		}
		switch ch {
		case '\'', '"', '`':
			quote = ch
			buf.WriteByte(ch)
		case ';':
			if s := strings.TrimSpace(buf.String()); s != "" {
				out = append(out, s)
			}
			buf.Reset()
		default:
			buf.WriteByte(ch)
		}
	}
	if s := strings.TrimSpace(buf.String()); s != "" {
		out = append(out, s)
	}
	return out
}
