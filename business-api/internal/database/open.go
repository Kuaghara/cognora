package database

import (
	"context"
	"database/sql"
	"fmt"
	"os"

	_ "github.com/go-sql-driver/mysql"
)

type sqlOpener interface {
	Open(driverName, dataSourceName string) (*sql.DB, error)
}

type defaultSQLOpener struct{}

func (defaultSQLOpener) Open(driverName, dataSourceName string) (*sql.DB, error) {
	return sql.Open(driverName, dataSourceName)
}

// Open resolves the configured DSN environment variable, opens MySQL, configures
// the pool, and verifies connectivity with a bounded ping.
func Open(ctx context.Context, cfg Config) (*sql.DB, error) {
	return openWith(ctx, cfg, os.LookupEnv, defaultSQLOpener{})
}

func openWith(ctx context.Context, cfg Config, lookupEnv func(string) (string, bool), opener sqlOpener) (*sql.DB, error) {
	cfg = cfg.withDefaults()
	dsn, err := cfg.resolveDSN(lookupEnv)
	if err != nil {
		return nil, err
	}

	db, err := opener.Open("mysql", dsn)
	if err != nil {
		return nil, fmt.Errorf("open business database: %w", err)
	}

	db.SetMaxOpenConns(cfg.MaxOpenConns)
	db.SetMaxIdleConns(cfg.MaxIdleConns)
	db.SetConnMaxLifetime(cfg.ConnMaxLifetime)
	db.SetConnMaxIdleTime(cfg.ConnMaxIdleTime)

	pingCtx, cancel := context.WithTimeout(ctx, cfg.PingTimeout)
	defer cancel()
	if err := db.PingContext(pingCtx); err != nil {
		_ = db.Close()
		return nil, fmt.Errorf("ping business database: %w", err)
	}
	return db, nil
}
