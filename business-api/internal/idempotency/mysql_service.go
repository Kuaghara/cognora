package idempotency

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"time"

	"github.com/go-sql-driver/mysql"
)

// MySQLService persists idempotency reservations in business_db.
type MySQLService struct {
	db *sql.DB
}

// NewMySQLService creates a database-backed idempotency service.
func NewMySQLService(db *sql.DB) (*MySQLService, error) {
	if db == nil {
		return nil, errors.New("idempotency database is required")
	}
	return &MySQLService{db: db}, nil
}

func (s *MySQLService) Claim(
	ctx context.Context,
	actorUserID string,
	key string,
	method string,
	path string,
	requestHash string,
	ttl time.Duration,
) (ClaimResult, error) {
	if ttl <= 0 {
		return ClaimResult{}, errors.New("idempotency TTL must be positive")
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return ClaimResult{}, fmt.Errorf("begin idempotency claim: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	var internalUserID uint64
	if err := tx.QueryRowContext(
		ctx,
		`SELECT id FROM users WHERE public_id=? AND is_deleted=0`,
		actorUserID,
	).Scan(&internalUserID); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return ClaimResult{}, ErrNotFound
		}
		return ClaimResult{}, fmt.Errorf("resolve idempotency user: %w", err)
	}

	now := time.Now().UTC()
	var existing Snapshot
	var existingMethod, existingPath, existingHash string
	var rawSnapshot []byte
	var expiresAt time.Time
	err = tx.QueryRowContext(
		ctx,
		`SELECT method,path,request_hash,response_snapshot,expires_at
		   FROM idempotency_keys
		  WHERE user_id=? AND `+"`key`"+`=? FOR UPDATE`,
		internalUserID,
		key,
	).Scan(
		&existingMethod,
		&existingPath,
		&existingHash,
		&rawSnapshot,
		&expiresAt,
	)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return ClaimResult{}, fmt.Errorf("read idempotency reservation: %w", err)
	}
	if err == nil {
		if !expiresAt.After(now) {
			if _, deleteErr := tx.ExecContext(
				ctx,
				`DELETE FROM idempotency_keys WHERE user_id=? AND `+"`key`"+`=?`,
				internalUserID,
				key,
			); deleteErr != nil {
				return ClaimResult{}, fmt.Errorf("delete expired idempotency key: %w", deleteErr)
			}
		} else {
			if existingMethod != method || existingPath != path || existingHash != requestHash {
				return ClaimResult{}, ErrConflict
			}
			if len(rawSnapshot) == 0 {
				return ClaimResult{}, ErrInProgress
			}
			if err := json.Unmarshal(rawSnapshot, &existing); err != nil {
				return ClaimResult{}, fmt.Errorf("decode idempotency response: %w", err)
			}
			if err := tx.Commit(); err != nil {
				return ClaimResult{}, fmt.Errorf("commit idempotency replay: %w", err)
			}
			return ClaimResult{Snapshot: &existing}, nil
		}
	}

	_, err = tx.ExecContext(
		ctx,
		`INSERT INTO idempotency_keys
		    (user_id, `+"`key`"+`, method, path, request_hash, expires_at)
		 VALUES (?, ?, ?, ?, ?, ?)`,
		internalUserID,
		key,
		method,
		path,
		requestHash,
		now.Add(ttl),
	)
	if err != nil {
		var mysqlErr *mysql.MySQLError
		if errors.As(err, &mysqlErr) && mysqlErr.Number == 1062 {
			return ClaimResult{}, ErrInProgress
		}
		return ClaimResult{}, fmt.Errorf("insert idempotency reservation: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return ClaimResult{}, fmt.Errorf("commit idempotency reservation: %w", err)
	}
	return ClaimResult{Acquired: true}, nil
}

func (s *MySQLService) Complete(
	ctx context.Context,
	actorUserID string,
	key string,
	requestHash string,
	snapshot Snapshot,
) error {
	encoded, err := json.Marshal(snapshot)
	if err != nil {
		return fmt.Errorf("encode idempotency response: %w", err)
	}
	result, err := s.db.ExecContext(
		ctx,
		`UPDATE idempotency_keys i
		    JOIN users u ON u.id=i.user_id
		    SET i.response_snapshot=?,i.updated_at=CURRENT_TIMESTAMP(6)
		  WHERE u.public_id=? AND i.`+"`key`"+`=? AND i.request_hash=?
		    AND i.response_snapshot IS NULL`,
		encoded,
		actorUserID,
		key,
		requestHash,
	)
	if err != nil {
		return fmt.Errorf("complete idempotency reservation: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("read idempotency completion rows: %w", err)
	}
	if affected != 1 {
		return ErrInProgress
	}
	return nil
}

func (s *MySQLService) Release(
	ctx context.Context,
	actorUserID string,
	key string,
	requestHash string,
) error {
	_, err := s.db.ExecContext(
		ctx,
		`DELETE i FROM idempotency_keys i
		    JOIN users u ON u.id=i.user_id
		  WHERE u.public_id=? AND i.`+"`key`"+`=? AND i.request_hash=?
		    AND i.response_snapshot IS NULL`,
		actorUserID,
		key,
		requestHash,
	)
	if err != nil {
		return fmt.Errorf("release idempotency reservation: %w", err)
	}
	return nil
}

var _ Service = (*MySQLService)(nil)
