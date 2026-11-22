package lease

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"
	"time"
)

// MySQLService persists Run lease authority in business_db.
type MySQLService struct {
	db  *sql.DB
	now func() time.Time
}

// NewMySQLService creates a database-backed Run lease service.
func NewMySQLService(db *sql.DB) (*MySQLService, error) {
	if db == nil {
		return nil, errors.New("run lease database is required")
	}
	return &MySQLService{
		db:  db,
		now: func() time.Time { return time.Now().UTC() },
	}, nil
}

func (s *MySQLService) Register(ctx context.Context, record Record) error {
	record, err := normalizeRecord(record, s.now())
	if err != nil {
		return err
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin run lease registration: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	var userID, spaceID uint64
	if err := tx.QueryRowContext(
		ctx,
		`SELECT u.id,s.id
		   FROM users u
		   JOIN learning_spaces s ON s.user_id=u.id
		  WHERE u.public_id=? AND u.is_deleted=0
		    AND s.public_id=? AND s.is_deleted=0
		  FOR UPDATE`,
		record.UserPublicID,
		record.SpacePublicID,
	).Scan(&userID, &spaceID); errors.Is(err, sql.ErrNoRows) {
		return ErrInvalid
	} else if err != nil {
		return fmt.Errorf("resolve run lease scope: %w", err)
	}

	var existingLeaseID string
	var existingGeneration uint64
	err = tx.QueryRowContext(
		ctx,
		`SELECT lease_id,lease_generation FROM run_leases WHERE run_id=? FOR UPDATE`,
		record.RunID,
	).Scan(&existingLeaseID, &existingGeneration)
	switch {
	case errors.Is(err, sql.ErrNoRows):
		_, err = tx.ExecContext(
			ctx,
			`INSERT INTO run_leases
			 (run_id,lease_id,lease_generation,user_id,space_id,conversation_id,
			  status,expires_at,created_at,updated_at)
			 VALUES (?,?,?,?,?,?,'ACTIVE',?,?,?)`,
			record.RunID,
			record.LeaseID,
			record.Generation,
			userID,
			spaceID,
			nullableString(record.ConversationID),
			record.ExpiresAt,
			s.now(),
			s.now(),
		)
		if err != nil {
			return fmt.Errorf("insert run lease: %w", err)
		}
	case err != nil:
		return fmt.Errorf("read run lease: %w", err)
	case existingGeneration > record.Generation:
		return ErrMismatch
	case existingGeneration == record.Generation && existingLeaseID != record.LeaseID:
		return ErrMismatch
	default:
		_, err = tx.ExecContext(
			ctx,
			`UPDATE run_leases
			    SET lease_id=?,lease_generation=?,user_id=?,space_id=?,
			        conversation_id=?,status='ACTIVE',expires_at=?,updated_at=?
			  WHERE run_id=?`,
			record.LeaseID,
			record.Generation,
			userID,
			spaceID,
			nullableString(record.ConversationID),
			record.ExpiresAt,
			s.now(),
			record.RunID,
		)
		if err != nil {
			return fmt.Errorf("update run lease: %w", err)
		}
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit run lease registration: %w", err)
	}
	return nil
}

func (s *MySQLService) Validate(ctx context.Context, record Record) error {
	record, err := normalizeIdentity(record)
	if err != nil {
		return err
	}
	var active int
	err = s.db.QueryRowContext(
		ctx,
		`SELECT 1
		   FROM run_leases l
		   JOIN users u ON u.id=l.user_id
		   JOIN learning_spaces s ON s.id=l.space_id
		  WHERE l.run_id=? AND l.lease_id=? AND l.lease_generation=?
		    AND u.public_id=? AND s.public_id=?
		    AND l.conversation_id=?
		    AND l.status='ACTIVE' AND l.expires_at>?
		  LIMIT 1`,
		record.RunID,
		record.LeaseID,
		record.Generation,
		record.UserPublicID,
		record.SpacePublicID,
		record.ConversationID,
		s.now(),
	).Scan(&active)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrInactive
	}
	if err != nil {
		return fmt.Errorf("validate run lease: %w", err)
	}
	return nil
}

func (s *MySQLService) Revoke(ctx context.Context, runID string, generation uint64) error {
	if strings.TrimSpace(runID) == "" || generation == 0 {
		return ErrInvalid
	}
	_, err := s.db.ExecContext(
		ctx,
		`UPDATE run_leases
		    SET status='REVOKED',updated_at=?
		  WHERE run_id=? AND lease_generation=?`,
		s.now(),
		runID,
		generation,
	)
	if err != nil {
		return fmt.Errorf("revoke run lease: %w", err)
	}
	return nil
}

func normalizeRecord(record Record, now time.Time) (Record, error) {
	record, err := normalizeIdentity(record)
	if err != nil {
		return Record{}, err
	}
	if record.Generation == 0 {
		return Record{}, ErrInvalid
	}
	record.ExpiresAt = record.ExpiresAt.UTC()
	if !record.ExpiresAt.After(now.UTC()) {
		return Record{}, ErrInvalid
	}
	return record, nil
}

func normalizeIdentity(record Record) (Record, error) {
	record.RunID = strings.TrimSpace(record.RunID)
	record.LeaseID = strings.TrimSpace(record.LeaseID)
	record.UserPublicID = strings.TrimSpace(record.UserPublicID)
	record.SpacePublicID = strings.TrimSpace(record.SpacePublicID)
	record.ConversationID = strings.TrimSpace(record.ConversationID)
	if record.RunID == "" || record.LeaseID == "" ||
		record.UserPublicID == "" || record.SpacePublicID == "" ||
		record.ConversationID == "" {
		return Record{}, ErrInvalid
	}
	return record, nil
}

func nullableString(value string) any {
	if value == "" {
		return nil
	}
	return value
}

var _ Service = (*MySQLService)(nil)
