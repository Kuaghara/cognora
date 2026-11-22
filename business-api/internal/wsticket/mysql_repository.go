package wsticket

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"
)

var _ Repository = (*MySQLRepository)(nil)

// MySQLRepository persists WebSocket ticket hashes in business_db.
type MySQLRepository struct {
	db *sql.DB
}

// NewMySQLRepository creates a MySQL-backed ticket repository.
func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("websocket ticket database is required")
	}
	return &MySQLRepository{db: db}, nil
}

// CreateForActiveSpace resolves the active space and inserts the ticket in one
// transaction. The active-space row lock prevents the binding from changing
// between resolution and insert.
func (r *MySQLRepository) CreateForActiveSpace(
	ctx context.Context,
	ticket NewTicket,
) (TicketRecord, error) {
	if err := validateCreateTicket(ticket); err != nil {
		return TicketRecord{}, err
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return TicketRecord{}, fmt.Errorf("begin websocket ticket transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	var (
		userInternalID  int64
		userPublicID    string
		spaceInternalID int64
		spacePublicID   string
	)
	err = tx.QueryRowContext(ctx, `
SELECT u.id, u.public_id, s.id, s.public_id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
WHERE u.public_id = ?
  AND u.is_deleted = 0
  AND s.is_active = 1
  AND s.is_deleted = 0
LIMIT 1
FOR UPDATE`, ticket.UserPublicID).Scan(
		&userInternalID,
		&userPublicID,
		&spaceInternalID,
		&spacePublicID,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return TicketRecord{}, ErrNoActiveSpace
	}
	if err != nil {
		return TicketRecord{}, fmt.Errorf("resolve active websocket ticket space: %w", err)
	}

	result, err := tx.ExecContext(ctx, `
INSERT INTO ws_tickets (user_id, space_id, purpose, resource_id, token_hash, expires_at, created_at)
VALUES (?, ?, ?, ?, ?, ?, ?)`,
		userInternalID,
		spaceInternalID,
		string(ticket.Purpose),
		nullableResourceID(ticket.ResourceID),
		ticket.TokenHash,
		ticket.ExpiresAt,
		ticket.CreatedAt,
	)
	if err != nil {
		return TicketRecord{}, fmt.Errorf("insert websocket ticket: %w", err)
	}
	internalID, err := result.LastInsertId()
	if err != nil {
		return TicketRecord{}, fmt.Errorf("read websocket ticket id: %w", err)
	}
	if internalID <= 0 {
		return TicketRecord{}, errors.New("created websocket ticket id is invalid")
	}
	if err := tx.Commit(); err != nil {
		return TicketRecord{}, fmt.Errorf("commit websocket ticket transaction: %w", err)
	}

	return TicketRecord{
		InternalID:      internalID,
		UserPublicID:    userPublicID,
		SpacePublicID:   spacePublicID,
		Purpose:         ticket.Purpose,
		ResourceID:      ticket.ResourceID,
		TokenHash:       ticket.TokenHash,
		CreatedAt:       ticket.CreatedAt,
		ExpiresAt:       ticket.ExpiresAt,
		UserInternalID:  userInternalID,
		SpaceInternalID: spaceInternalID,
	}, nil
}

// Consume locks the matching row, validates every binding, and conditionally
// writes used_at before committing. Any lookup or binding mismatch collapses to
// ErrInvalidTicket so callers cannot distinguish invalid-ticket causes.
func (r *MySQLRepository) Consume(
	ctx context.Context,
	request ConsumeRequest,
) (ConsumedTicket, error) {
	if err := validateConsumeRequest(request); err != nil {
		return ConsumedTicket{}, err
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return ConsumedTicket{}, fmt.Errorf("begin websocket ticket consume transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	var (
		internalID    int64
		userPublicID  string
		spacePublicID string
		purpose       string
		resourceID    sql.NullString
		expiresAt     time.Time
		usedAt        sql.NullTime
	)
	err = tx.QueryRowContext(ctx, `
SELECT t.id, u.public_id, s.public_id, t.purpose, t.resource_id, t.expires_at, t.used_at
FROM ws_tickets AS t
JOIN users AS u ON u.id = t.user_id
JOIN learning_spaces AS s ON s.id = t.space_id AND s.user_id = t.user_id
WHERE t.token_hash = ?
  AND u.is_deleted = 0
  AND s.is_deleted = 0
LIMIT 1
FOR UPDATE`, request.TokenHash).Scan(
		&internalID,
		&userPublicID,
		&spacePublicID,
		&purpose,
		&resourceID,
		&expiresAt,
		&usedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return ConsumedTicket{}, ErrInvalidTicket
	}
	if err != nil {
		return ConsumedTicket{}, fmt.Errorf("load websocket ticket: %w", err)
	}
	if usedAt.Valid ||
		!expiresAt.After(request.Now) ||
		Purpose(purpose) != request.Purpose ||
		!resourceIDMatches(resourceID, request.ResourceID) {
		return ConsumedTicket{}, ErrInvalidTicket
	}

	result, err := tx.ExecContext(ctx, `
UPDATE ws_tickets
SET used_at = ?
WHERE id = ?
  AND used_at IS NULL
  AND expires_at > ?`,
		request.Now,
		internalID,
		request.Now,
	)
	if err != nil {
		return ConsumedTicket{}, fmt.Errorf("consume websocket ticket: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return ConsumedTicket{}, fmt.Errorf("read consumed websocket ticket count: %w", err)
	}
	if affected != 1 {
		return ConsumedTicket{}, ErrInvalidTicket
	}
	if err := tx.Commit(); err != nil {
		return ConsumedTicket{}, fmt.Errorf("commit websocket ticket consumption: %w", err)
	}

	return ConsumedTicket{
		UserPublicID:  userPublicID,
		SpacePublicID: spacePublicID,
		Purpose:       request.Purpose,
		ResourceID:    request.ResourceID,
		ExpiresAt:     expiresAt,
	}, nil
}

func validateCreateTicket(ticket NewTicket) error {
	if _, err := normalizePublicID(ticket.UserPublicID); err != nil {
		return err
	}
	if _, err := normalizePurpose(ticket.Purpose); err != nil {
		return err
	}
	if _, err := normalizeResourceID(ticket.ResourceID); err != nil {
		return err
	}
	if err := validateTokenHash(ticket.TokenHash); err != nil {
		return ErrInvalidInput
	}
	if ticket.CreatedAt.IsZero() || ticket.ExpiresAt.IsZero() || !ticket.ExpiresAt.After(ticket.CreatedAt) {
		return ErrInvalidInput
	}
	return nil
}

func validateConsumeRequest(request ConsumeRequest) error {
	if err := validateTokenHash(request.TokenHash); err != nil {
		return ErrInvalidInput
	}
	if !request.Purpose.Valid() {
		return ErrInvalidInput
	}
	if _, err := normalizeResourceID(request.ResourceID); err != nil {
		return err
	}
	if request.Now.IsZero() {
		return ErrInvalidInput
	}
	return nil
}

func resourceIDMatches(stored sql.NullString, expected string) bool {
	if expected == "" {
		return !stored.Valid
	}
	return stored.Valid && stored.String == expected
}

func nullableResourceID(resourceID string) any {
	if resourceID == "" {
		return nil
	}
	return resourceID
}
