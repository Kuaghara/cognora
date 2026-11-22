package database

import (
	"errors"
	"fmt"
	"os"
	"regexp"
	"strings"
	"time"
)

const (
	defaultMaxOpenConns    = 20
	defaultMaxIdleConns    = 10
	defaultConnMaxLifetime = 30 * time.Minute
	defaultConnMaxIdleTime = 5 * time.Minute
	defaultPingTimeout     = 5 * time.Second
)

var dsnEnvNamePattern = regexp.MustCompile(`^[A-Za-z_][A-Za-z0-9_]*$`)

// Config controls the MySQL connection owned by business-api.
type Config struct {
	DSNEnv          string
	MaxOpenConns    int
	MaxIdleConns    int
	ConnMaxLifetime time.Duration
	ConnMaxIdleTime time.Duration
	PingTimeout     time.Duration
}

// DefaultConfig returns production-safe connection defaults for one DSN env var.
func DefaultConfig(dsnEnv string) Config {
	return Config{
		DSNEnv:          dsnEnv,
		MaxOpenConns:    defaultMaxOpenConns,
		MaxIdleConns:    defaultMaxIdleConns,
		ConnMaxLifetime: defaultConnMaxLifetime,
		ConnMaxIdleTime: defaultConnMaxIdleTime,
		PingTimeout:     defaultPingTimeout,
	}
}

func (c Config) withDefaults() Config {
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
		c.ConnMaxIdleTime = defaultConnMaxIdleTime
	}
	if c.PingTimeout == 0 {
		c.PingTimeout = defaultPingTimeout
	}
	return c
}

// Validate rejects invalid environment references and pool settings.
func (c Config) Validate() error {
	dsnEnv := strings.TrimSpace(c.DSNEnv)
	if dsnEnv == "" {
		return errors.New("database DSN environment variable name is required")
	}
	if !dsnEnvNamePattern.MatchString(dsnEnv) {
		return fmt.Errorf("database DSN environment variable name %q is invalid", dsnEnv)
	}
	if c.MaxOpenConns <= 0 {
		return errors.New("database max open connections must be positive")
	}
	if c.MaxIdleConns < 0 {
		return errors.New("database max idle connections cannot be negative")
	}
	if c.MaxIdleConns > c.MaxOpenConns {
		return errors.New("database max idle connections cannot exceed max open connections")
	}
	if c.ConnMaxLifetime <= 0 {
		return errors.New("database connection max lifetime must be positive")
	}
	if c.ConnMaxIdleTime <= 0 {
		return errors.New("database connection max idle time must be positive")
	}
	if c.PingTimeout <= 0 {
		return errors.New("database ping timeout must be positive")
	}
	return nil
}

func (c Config) resolveDSN(lookupEnv func(string) (string, bool)) (string, error) {
	if err := c.Validate(); err != nil {
		return "", err
	}
	if lookupEnv == nil {
		lookupEnv = os.LookupEnv
	}
	dsnEnv := strings.TrimSpace(c.DSNEnv)
	dsn, ok := lookupEnv(dsnEnv)
	if !ok || strings.TrimSpace(dsn) == "" {
		return "", fmt.Errorf("database DSN environment variable %s is not set", dsnEnv)
	}
	return dsn, nil
}
