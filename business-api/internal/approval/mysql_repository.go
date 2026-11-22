package approval

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"
)

type MySQLRepository struct {
	db *sql.DB
}

func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("approval database is required")
	}
	return &MySQLRepository{db: db}, nil
}

func (r *MySQLRepository) Create(
	ctx context.Context,
	actorUserID, spaceID string,
	grant Grant,
) error {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	var userID int64
	var internalSpaceID int64
	if err := tx.QueryRowContext(
		ctx,
		`SELECT u.id,s.id FROM users u JOIN learning_spaces s ON s.user_id=u.id
		  WHERE u.public_id=? AND s.public_id=? AND s.is_active=1 AND s.is_deleted=0
		  FOR UPDATE`,
		actorUserID,
		spaceID,
	).Scan(&userID, &internalSpaceID); errors.Is(err, sql.ErrNoRows) {
		return ErrInvalidInput
	} else if err != nil {
		return err
	}
	var existing int
	err = tx.QueryRowContext(
		ctx,
		"SELECT 1 FROM approval_grants WHERE run_id=? AND sequence_no=? FOR UPDATE",
		grant.RunID,
		grant.Sequence,
	).Scan(&existing)
	if err == nil {
		return ErrConflict
	}
	if !errors.Is(err, sql.ErrNoRows) {
		return err
	}
	_, err = tx.ExecContext(
		ctx,
		`INSERT INTO approval_grants
		 (public_id,user_id,space_id,conversation_id,run_id,sequence_no,
		  pending_tool_name,execution_tool_name,execution_args_hash,preview_json,
		  status,expires_at)
		 VALUES (?,?,?,?,?,?,?,?,?,?,'CONFIRMED',?)`,
		grant.PublicID,
		userID,
		internalSpaceID,
		grant.ConversationID,
		grant.RunID,
		grant.Sequence,
		grant.PendingToolName,
		grant.ToolName,
		grant.ExecutionArgsHash,
		grant.PreviewJSON,
		grant.ExpiresAt,
	)
	if err != nil {
		return fmt.Errorf("insert approval grant: %w", err)
	}
	return tx.Commit()
}

func (r *MySQLRepository) Consume(
	ctx context.Context,
	actorUserID, spaceID, runID string,
	sequenceNo int,
	toolName, argsHash string,
	now time.Time,
) error {
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	var status string
	var storedTool string
	var storedHash string
	var expiresAt time.Time
	err = tx.QueryRowContext(
		ctx,
		`SELECT g.status,g.execution_tool_name,g.execution_args_hash,g.expires_at
		   FROM approval_grants g
		   JOIN users u ON u.id=g.user_id
		   JOIN learning_spaces s ON s.id=g.space_id
		  WHERE u.public_id=? AND s.public_id=? AND g.run_id=? AND g.sequence_no=?
		  FOR UPDATE`,
		actorUserID,
		spaceID,
		runID,
		sequenceNo,
	).Scan(&status, &storedTool, &storedHash, &expiresAt)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}
	if status == "CONSUMED" {
		return ErrConsumed
	}
	if !expiresAt.After(now) {
		return ErrExpired
	}
	if storedTool != toolName || storedHash != argsHash {
		return ErrMismatch
	}
	result, err := tx.ExecContext(
		ctx,
		`UPDATE approval_grants
		    SET status='CONSUMED',consumed_at=?
		  WHERE run_id=? AND sequence_no=? AND status='CONFIRMED'`,
		now,
		runID,
		sequenceNo,
	)
	if err != nil {
		return err
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return err
	}
	if affected != 1 {
		return ErrConsumed
	}
	return tx.Commit()
}
