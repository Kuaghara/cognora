package database

import (
	"context"
	"database/sql"
	"database/sql/driver"
	"errors"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func TestConfigValidate(t *testing.T) {
	tests := []struct {
		name    string
		mutate  func(*Config)
		wantErr string
	}{
		{
			name:    "missing env name",
			mutate:  func(cfg *Config) { cfg.DSNEnv = " " },
			wantErr: "environment variable name is required",
		},
		{
			name:    "invalid env name",
			mutate:  func(cfg *Config) { cfg.DSNEnv = "BUSINESS-DB" },
			wantErr: "is invalid",
		},
		{
			name:    "negative max idle",
			mutate:  func(cfg *Config) { cfg.MaxIdleConns = -1 },
			wantErr: "max idle connections cannot be negative",
		},
		{
			name: "idle exceeds open",
			mutate: func(cfg *Config) {
				cfg.MaxOpenConns = 2
				cfg.MaxIdleConns = 3
			},
			wantErr: "cannot exceed max open",
		},
		{
			name:    "negative ping timeout",
			mutate:  func(cfg *Config) { cfg.PingTimeout = -time.Second },
			wantErr: "ping timeout must be positive",
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			cfg := DefaultConfig("BUSINESS_DB_DSN")
			test.mutate(&cfg)
			err := cfg.Validate()
			if err == nil || !strings.Contains(err.Error(), test.wantErr) {
				t.Fatalf("Validate() error = %v, want containing %q", err, test.wantErr)
			}
		})
	}
}

func TestResolveDSN(t *testing.T) {
	cfg := DefaultConfig("BUSINESS_DB_DSN")

	t.Run("missing", func(t *testing.T) {
		_, err := cfg.resolveDSN(func(string) (string, bool) { return "", false })
		if err == nil || !strings.Contains(err.Error(), "is not set") {
			t.Fatalf("resolveDSN() error = %v, want not set", err)
		}
	})

	t.Run("empty", func(t *testing.T) {
		_, err := cfg.resolveDSN(func(string) (string, bool) { return "   ", true })
		if err == nil || !strings.Contains(err.Error(), "is not set") {
			t.Fatalf("resolveDSN() error = %v, want not set", err)
		}
	})

	t.Run("success", func(t *testing.T) {
		const want = "user:pass@tcp(127.0.0.1:3306)/business_db?parseTime=true"
		got, err := cfg.resolveDSN(func(key string) (string, bool) {
			if key != "BUSINESS_DB_DSN" {
				t.Fatalf("lookup key = %q", key)
			}
			return want, true
		})
		if err != nil {
			t.Fatalf("resolveDSN() error = %v", err)
		}
		if got != want {
			t.Fatalf("resolveDSN() = %q, want %q", got, want)
		}
	})
	t.Run("trims env name", func(t *testing.T) {
		cfg := DefaultConfig(" BUSINESS_DB_DSN ")
		got, err := cfg.resolveDSN(func(key string) (string, bool) {
			if key != "BUSINESS_DB_DSN" {
				t.Fatalf("lookup key = %q", key)
			}
			return "trimmed", true
		})
		if err != nil {
			t.Fatalf("resolveDSN() error = %v", err)
		}
		if got != "trimmed" {
			t.Fatalf("resolveDSN() = %q", got)
		}
	})

}

func TestOpenStopsBeforeDriverWhenDSNIsMissing(t *testing.T) {
	opener := &recordingOpener{}
	_, err := openWith(
		context.Background(),
		DefaultConfig("BUSINESS_DB_DSN"),
		func(string) (string, bool) { return "", false },
		opener,
	)
	if err == nil || !strings.Contains(err.Error(), "is not set") {
		t.Fatalf("openWith() error = %v, want missing DSN", err)
	}
	if opener.called {
		t.Fatal("database opener was called for missing DSN")
	}
}

func TestOpenConfiguresPoolAndPings(t *testing.T) {
	const wantDSN = "test:test@tcp(127.0.0.1:3306)/business_db"
	opener := &fakeSQLOpener{}
	cfg := DefaultConfig("BUSINESS_DB_DSN")
	cfg.MaxOpenConns = 7
	cfg.MaxIdleConns = 3
	pingBefore := fakePingCount.Load()

	db, err := openWith(
		context.Background(),
		cfg,
		func(string) (string, bool) { return wantDSN, true },
		opener,
	)
	if err != nil {
		t.Fatalf("openWith() error = %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	if opener.dsn != wantDSN {
		t.Fatalf("opener DSN = %q, want %q", opener.dsn, wantDSN)
	}
	if got := db.Stats().MaxOpenConnections; got != cfg.MaxOpenConns {
		t.Fatalf("max open connections = %d, want %d", got, cfg.MaxOpenConns)
	}
	if fakePingCount.Load() == pingBefore {
		t.Fatal("database ping was not called")
	}
}

type recordingOpener struct {
	called bool
}

func (o *recordingOpener) Open(string, string) (*sql.DB, error) {
	o.called = true
	return nil, errors.New("not implemented")
}

const fakeDriverName = "business_api_database_test"

var (
	registerFakeDriver sync.Once
	fakePingCount      atomic.Int64
)

type fakeSQLOpener struct {
	dsn string
}

func (o *fakeSQLOpener) Open(_, dsn string) (*sql.DB, error) {
	o.dsn = dsn
	registerFakeDriver.Do(func() {
		sql.Register(fakeDriverName, fakeDriver{})
	})
	return sql.Open(fakeDriverName, dsn)
}

type fakeDriver struct{}

func (fakeDriver) Open(string) (driver.Conn, error) {
	return fakeConn{}, nil
}

type fakeConn struct{}

func (fakeConn) Prepare(string) (driver.Stmt, error) {
	return nil, errors.New("prepare is not implemented")
}

func (fakeConn) Close() error { return nil }

func (fakeConn) Begin() (driver.Tx, error) {
	return nil, errors.New("begin is not implemented")
}

func (fakeConn) Ping(context.Context) error {
	fakePingCount.Add(1)
	return nil
}
