package database

import (
	"context"
	"errors"
	"strings"
	"testing"
	"testing/fstest"

	"github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

func TestEnsureDSNParams(t *testing.T) {
	got, err := EnsureDSNParams("user:pass@tcp(127.0.0.1:3306)/cognora")
	if err != nil {
		t.Fatalf("EnsureDSNParams() error = %v", err)
	}
	for _, want := range []string{"parseTime=true", "charset=utf8mb4", "loc=UTC"} {
		if !strings.Contains(got, want) {
			t.Fatalf("DSN %q missing %q", got, want)
		}
	}
	if _, err := EnsureDSNParams(""); err == nil {
		t.Fatalf("expected error on empty DSN")
	}
}

func TestInTxCommitNestedAndRollback(t *testing.T) {
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New() error = %v", err)
	}
	defer func() { _ = rawDB.Close() }()
	db := New(sqlx.NewDb(rawDB, "mysql"))

	t.Run("commit with nested reuse", func(t *testing.T) {
		mock.ExpectBegin()
		mock.ExpectExec("INSERT INTO a").WillReturnResult(sqlmock.NewResult(1, 1))
		mock.ExpectExec("INSERT INTO b").WillReturnResult(sqlmock.NewResult(1, 1))
		mock.ExpectCommit()

		if db.Conn(context.Background()) != db.SQLX() {
			t.Fatalf("expected *sqlx.DB outside tx")
		}
		err := db.InTx(context.Background(), func(ctx context.Context) error {
			if _, ok := db.Conn(ctx).(*sqlx.Tx); !ok {
				t.Fatalf("expected *sqlx.Tx inside InTx")
			}
			if _, e := db.Conn(ctx).ExecContext(ctx, "INSERT INTO a VALUES (1)"); e != nil {
				return e
			}
			return db.InTx(ctx, func(inner context.Context) error {
				_, e := db.Conn(inner).ExecContext(inner, "INSERT INTO b VALUES (2)")
				return e
			})
		})
		if err != nil {
			t.Fatalf("InTx() error = %v", err)
		}
	})

	t.Run("rollback on error", func(t *testing.T) {
		mock.ExpectBegin()
		mock.ExpectRollback()
		wantErr := errors.New("biz failed")
		gotErr := db.InTx(context.Background(), func(ctx context.Context) error {
			return wantErr
		})
		if !errors.Is(gotErr, wantErr) {
			t.Fatalf("got %v, want %v", gotErr, wantErr)
		}
	})

	t.Run("rollback on panic", func(t *testing.T) {
		mock.ExpectBegin()
		mock.ExpectRollback()
		defer func() {
			if rec := recover(); rec != "tx-panic" {
				t.Fatalf("recover = %v, want tx-panic", rec)
			}
		}()
		_ = db.InTx(context.Background(), func(ctx context.Context) error {
			panic("tx-panic")
		})
	})

	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet sqlmock expectations: %v", err)
	}
}

func TestMigrateApplySkipAndTamper(t *testing.T) {
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New() error = %v", err)
	}
	defer func() { _ = rawDB.Close() }()
	db := sqlx.NewDb(rawDB, "mysql")

	sql1 := "-- table 1\nCREATE TABLE IF NOT EXISTS t1 (id BIGINT PRIMARY KEY);"
	sql2 := "-- table 2\nCREATE TABLE IF NOT EXISTS t2 (id BIGINT PRIMARY KEY);"
	files := fstest.MapFS{
		"0001_t1.sql": &fstest.MapFile{Data: []byte(sql1)},
		"0002_t2.sql": &fstest.MapFile{Data: []byte(sql2)},
	}

	t.Run("apply new and skip applied", func(t *testing.T) {
		mock.ExpectExec("CREATE TABLE IF NOT EXISTS schema_migrations").
			WillReturnResult(sqlmock.NewResult(0, 0))
		rows := sqlmock.NewRows([]string{"filename", "checksum"}).
			AddRow("0001_t1.sql", cognorautil.SHA256Hex(sql1))
		mock.ExpectQuery("SELECT filename, checksum FROM schema_migrations").WillReturnRows(rows)
		mock.ExpectExec("CREATE TABLE IF NOT EXISTS t2").
			WillReturnResult(sqlmock.NewResult(0, 0))
		mock.ExpectExec("INSERT INTO schema_migrations").
			WithArgs("0002_t2.sql", cognorautil.SHA256Hex(sql2)).
			WillReturnResult(sqlmock.NewResult(1, 1))

		n, err := Migrate(context.Background(), db, files)
		if err != nil {
			t.Fatalf("Migrate() error = %v", err)
		}
		if n != 1 {
			t.Fatalf("applied = %d, want 1", n)
		}
	})

	t.Run("checksum mismatch fails", func(t *testing.T) {
		mock.ExpectExec("CREATE TABLE IF NOT EXISTS schema_migrations").
			WillReturnResult(sqlmock.NewResult(0, 0))
		rows := sqlmock.NewRows([]string{"filename", "checksum"}).
			AddRow("0001_t1.sql", strings.Repeat("0", 64))
		mock.ExpectQuery("SELECT filename, checksum FROM schema_migrations").WillReturnRows(rows)

		_, err := Migrate(context.Background(), db, files)
		if err == nil || !strings.Contains(err.Error(), "checksum mismatch") {
			t.Fatalf("expected checksum mismatch, got %v", err)
		}
	})

	t.Run("multi statement rejected", func(t *testing.T) {
		bad := fstest.MapFS{
			"0001_bad.sql": &fstest.MapFile{Data: []byte("CREATE TABLE a (id INT); CREATE TABLE b (id INT);")},
		}
		mock.ExpectExec("CREATE TABLE IF NOT EXISTS schema_migrations").
			WillReturnResult(sqlmock.NewResult(0, 0))
		mock.ExpectQuery("SELECT filename, checksum FROM schema_migrations").
			WillReturnRows(sqlmock.NewRows([]string{"filename", "checksum"}))

		_, err := Migrate(context.Background(), db, bad)
		if err == nil || !strings.Contains(err.Error(), "want exactly 1") {
			t.Fatalf("expected single statement error, got %v", err)
		}
	})

	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet expectations: %v", err)
	}
}
