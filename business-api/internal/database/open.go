// Package database 提供单库 cognora MySQL 8.4 连接池、嵌入式迁移与跨包事务透传。
package database

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"

	mysqldriver "github.com/go-sql-driver/mysql"
	"github.com/jmoiron/sqlx"
)

const (
	defaultMaxOpenConns    = 20
	defaultMaxIdleConns    = 10
	defaultConnMaxLifetime = 30 * time.Minute
	defaultConnIdleTime    = 5 * time.Minute
	defaultPingTimeout     = 5 * time.Second
)

// PoolConfig 控制 business-api 独享的 MySQL 8.4 连接池参数。
type PoolConfig struct {
	DSN             string
	MaxOpenConns    int
	MaxIdleConns    int
	ConnMaxLifetime time.Duration
	ConnMaxIdleTime time.Duration
	PingTimeout     time.Duration
}

// DefaultPoolConfig 返回生产默认连接池配置。
func DefaultPoolConfig(dsn string) PoolConfig {
	return PoolConfig{
		DSN:             dsn,
		MaxOpenConns:    defaultMaxOpenConns,
		MaxIdleConns:    defaultMaxIdleConns,
		ConnMaxLifetime: defaultConnMaxLifetime,
		ConnMaxIdleTime: defaultConnIdleTime,
		PingTimeout:     defaultPingTimeout,
	}
}

func (c PoolConfig) withDefaults() PoolConfig {
	if c.MaxOpenConns == 0 {
		c.MaxOpenConns = defaultMaxOpenConns
	}
	if c.MaxIdleConns == 0 {
		c.MaxIdleConns = defaultMaxIdleConns
	}
	if c.ConnMaxLifetime == 0 {
		c.ConnMaxLifetime = defaultConnMaxLifetime
	}
	if c.ConnMaxIdleTime == 0 {
		c.ConnMaxIdleTime = defaultConnIdleTime
	}
	if c.PingTimeout == 0 {
		c.PingTimeout = defaultPingTimeout
	}
	return c
}

// Validate 校验 DSN 与连接池参数合法性。
func (c PoolConfig) Validate() error {
	if strings.TrimSpace(c.DSN) == "" {
		return errors.New("database DSN is required")
	}
	if c.MaxOpenConns <= 0 {
		return errors.New("max open connections must be positive")
	}
	if c.MaxIdleConns < 0 || c.MaxIdleConns > c.MaxOpenConns {
		return errors.New("max idle connections must be within [0, max_open]")
	}
	if c.ConnMaxLifetime <= 0 || c.ConnMaxIdleTime <= 0 || c.PingTimeout <= 0 {
		return errors.New("connection lifetimes and ping timeout must be positive")
	}
	return nil
}

// EnsureDSNParams 强制补齐 parseTime=true、charset=utf8mb4 与 loc=UTC，避免时区/字符集漂移。
func EnsureDSNParams(raw string) (string, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return "", errors.New("database DSN is required")
	}
	parsed, err := mysqldriver.ParseDSN(trimmed)
	if err != nil {
		return "", fmt.Errorf("parse mysql DSN: %w", err)
	}
	parsed.ParseTime = true
	parsed.Loc = time.UTC
	if parsed.Params == nil {
		parsed.Params = make(map[string]string)
	}
	parsed.Params["charset"] = "utf8mb4"
	out := parsed.FormatDSN()
	if !strings.Contains(out, "loc=") {
		sep := "&"
		if !strings.Contains(out, "?") {
			sep = "?"
		}
		out += sep + "loc=UTC"
	}
	return out, nil
}

// Open 建立单库 MySQL 连接池并执行带超时的连通性探测。
func Open(ctx context.Context, cfg PoolConfig) (*DB, error) {
	cfg = cfg.withDefaults()
	if err := cfg.Validate(); err != nil {
		return nil, err
	}
	dsn, err := EnsureDSNParams(cfg.DSN)
	if err != nil {
		return nil, err
	}
	rawDB, err := sqlx.Open("mysql", dsn)
	if err != nil {
		return nil, fmt.Errorf("open mysql: %w", err)
	}
	rawDB.SetMaxOpenConns(cfg.MaxOpenConns)
	rawDB.SetMaxIdleConns(cfg.MaxIdleConns)
	rawDB.SetConnMaxLifetime(cfg.ConnMaxLifetime)
	rawDB.SetConnMaxIdleTime(cfg.ConnMaxIdleTime)

	pingCtx, cancel := context.WithTimeout(ctx, cfg.PingTimeout)
	defer cancel()
	if err := rawDB.PingContext(pingCtx); err != nil {
		_ = rawDB.Close()
		return nil, fmt.Errorf("ping mysql: %w", err)
	}
	return New(rawDB), nil
}
