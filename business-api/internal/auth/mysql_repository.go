package auth

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"
	"time"

	mysqldriver "github.com/go-sql-driver/mysql"

	"github.com/Kuaghara/complection/business-api/internal/user"
)

var _ Repository = (*MySQLRepository)(nil)

// MySQLRepository implements the authentication persistence boundary on MySQL.
// Opaque domain token IDs are never written to refresh_tokens.id; that column is
// the database's internal auto-increment identity used for rotation links.
type MySQLRepository struct {
	db *sql.DB
}

// NewMySQLRepository creates a MySQL-backed authentication repository.
func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("authentication database is required")
	}
	return &MySQLRepository{db: db}, nil
}

func (r *MySQLRepository) CreateUserWithRefreshToken(
	ctx context.Context,
	account user.User,
	refresh RefreshTokenRecord,
) (user.User, error) {
	if err := validateAuthContext(ctx); err != nil {
		return user.User{}, err
	}
	if account.PublicID == "" || account.Username == "" || account.PasswordHash == "" {
		return user.User{}, ErrInvalidInput
	}
	if refresh.TokenHash == "" || refresh.FamilyID == "" || refresh.DeviceID == "" || refresh.ExpiresAt.IsZero() {
		return user.User{}, ErrInvalidInput
	}
	if account.CreatedAt.IsZero() {
		account.CreatedAt = time.Now().UTC()
	}
	if account.UpdatedAt.IsZero() {
		account.UpdatedAt = account.CreatedAt
	}
	if refresh.CreatedAt.IsZero() {
		refresh.CreatedAt = account.CreatedAt
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return user.User{}, fmt.Errorf("begin create user transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	result, err := tx.ExecContext(ctx, `
INSERT INTO users (public_id, username, password_hash, display_name, avatar_key, grade, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
		account.PublicID,
		account.Username,
		account.PasswordHash,
		nullableString(account.DisplayName),
		account.AvatarKey,
		nullableString(account.Grade),
		account.CreatedAt,
		account.UpdatedAt,
	)
	if err != nil {
		return user.User{}, mapAuthDuplicate(err)
	}
	userID, err := result.LastInsertId()
	if err != nil {
		return user.User{}, fmt.Errorf("read created user id: %w", err)
	}
	if userID <= 0 {
		return user.User{}, errors.New("created user id is invalid")
	}
	account.ID = userID

	if _, err := insertRefreshToken(ctx, tx, refresh, userID, nil); err != nil {
		return user.User{}, err
	}
	if err := tx.Commit(); err != nil {
		return user.User{}, fmt.Errorf("commit create user transaction: %w", err)
	}
	return account, nil
}

func (r *MySQLRepository) FindUserByNormalizedUsername(ctx context.Context, username string) (user.User, error) {
	if err := validateAuthContext(ctx); err != nil {
		return user.User{}, err
	}
	row := r.db.QueryRowContext(ctx, `
SELECT id, public_id, username, password_hash, display_name, avatar_key, grade, created_at, updated_at
FROM users
WHERE username = ? AND is_deleted = 0
LIMIT 1`, username)
	return scanAuthUser(row)
}

func (r *MySQLRepository) FindUserByPublicID(ctx context.Context, publicID string) (user.User, error) {
	if err := validateAuthContext(ctx); err != nil {
		return user.User{}, err
	}
	row := r.db.QueryRowContext(ctx, `
SELECT id, public_id, username, password_hash, display_name, avatar_key, grade, created_at, updated_at
FROM users
WHERE public_id = ? AND is_deleted = 0
LIMIT 1`, publicID)
	return scanAuthUser(row)
}

func (r *MySQLRepository) CreateRefreshToken(ctx context.Context, refresh RefreshTokenRecord) error {
	if err := validateAuthContext(ctx); err != nil {
		return err
	}
	if refresh.UserID <= 0 || refresh.TokenHash == "" || refresh.FamilyID == "" ||
		refresh.DeviceID == "" || refresh.ExpiresAt.IsZero() {
		return ErrInvalidInput
	}
	if refresh.CreatedAt.IsZero() {
		refresh.CreatedAt = time.Now().UTC()
	}
	if _, err := insertRefreshToken(ctx, r.db, refresh, refresh.UserID, nil); err != nil {
		return err
	}
	return nil
}

func (r *MySQLRepository) RotateRefreshToken(
	ctx context.Context,
	request RotateRefreshTokenRequest,
) (RotateRefreshTokenResult, error) {
	if err := validateAuthContext(ctx); err != nil {
		return RotateRefreshTokenResult{}, err
	}
	if request.CurrentTokenHash == "" || request.DeviceID == "" || request.Now.IsZero() {
		return RotateRefreshTokenResult{}, ErrInvalidRefreshToken
	}
	next := request.NextToken
	if next.TokenHash == "" || next.TokenHash == request.CurrentTokenHash ||
		next.FamilyID != "" || next.UserID != 0 ||
		(next.DeviceID != "" && next.DeviceID != request.DeviceID) ||
		next.ExpiresAt.IsZero() || !next.ExpiresAt.After(request.Now) {
		return RotateRefreshTokenResult{}, ErrInvalidInput
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return RotateRefreshTokenResult{}, fmt.Errorf("begin refresh rotation transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	var (
		currentID       int64
		currentUserID   int64
		currentDeviceID string
		currentFamilyID string
		currentHash     string
		rotatedTo       sql.NullInt64
		currentExpires  time.Time
		revokedAt       sql.NullTime
		account         user.User
		displayName     sql.NullString
		grade           sql.NullString
	)
	row := tx.QueryRowContext(ctx, `
SELECT
    rt.id, rt.user_id, rt.device_id, rt.family_id, rt.token_hash,
    rt.rotated_to, rt.expires_at, rt.revoked_at,
    u.id, u.public_id, u.username, u.password_hash, u.display_name,
    u.avatar_key, u.grade, u.created_at, u.updated_at
FROM refresh_tokens AS rt
JOIN users AS u ON u.id = rt.user_id
WHERE rt.token_hash = ? AND u.is_deleted = 0
FOR UPDATE`, request.CurrentTokenHash)
	err = row.Scan(
		&currentID,
		&currentUserID,
		&currentDeviceID,
		&currentFamilyID,
		&currentHash,
		&rotatedTo,
		&currentExpires,
		&revokedAt,
		&account.ID,
		&account.PublicID,
		&account.Username,
		&account.PasswordHash,
		&displayName,
		&account.AvatarKey,
		&grade,
		&account.CreatedAt,
		&account.UpdatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return RotateRefreshTokenResult{}, ErrInvalidRefreshToken
	}
	if err != nil {
		return RotateRefreshTokenResult{}, fmt.Errorf("lock refresh token: %w", err)
	}
	account.DisplayName = displayName.String
	account.Grade = grade.String
	if currentUserID != account.ID || currentHash != request.CurrentTokenHash {
		return RotateRefreshTokenResult{}, ErrInvalidRefreshToken
	}
	if currentDeviceID != request.DeviceID {
		return RotateRefreshTokenResult{}, ErrInvalidRefreshToken
	}

	if rotatedTo.Valid {
		if err := revokeRefreshFamily(ctx, tx, currentFamilyID, request.Now); err != nil {
			return RotateRefreshTokenResult{}, err
		}
		if err := tx.Commit(); err != nil {
			return RotateRefreshTokenResult{}, fmt.Errorf("commit refresh replay revocation: %w", err)
		}
		return RotateRefreshTokenResult{}, ErrRefreshReplay
	}
	if revokedAt.Valid || !request.Now.Before(currentExpires) {
		return RotateRefreshTokenResult{}, ErrInvalidRefreshToken
	}

	next.DeviceID = currentDeviceID
	next.FamilyID = currentFamilyID
	successorID, err := insertRefreshToken(ctx, tx, next, currentUserID, &currentID)
	if err != nil {
		return RotateRefreshTokenResult{}, err
	}
	result, err := tx.ExecContext(ctx, `
UPDATE refresh_tokens
SET rotated_to = ?, last_used_at = ?, revoked_at = ?
WHERE id = ? AND rotated_to IS NULL AND revoked_at IS NULL`,
		successorID,
		request.Now,
		request.Now,
		currentID,
	)
	if err != nil {
		return RotateRefreshTokenResult{}, fmt.Errorf("consume refresh token: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return RotateRefreshTokenResult{}, fmt.Errorf("read refresh token update count: %w", err)
	}
	if affected != 1 {
		return RotateRefreshTokenResult{}, ErrInvalidRefreshToken
	}
	if err := tx.Commit(); err != nil {
		return RotateRefreshTokenResult{}, fmt.Errorf("commit refresh rotation: %w", err)
	}
	return RotateRefreshTokenResult{User: account, FamilyID: currentFamilyID}, nil
}

func (r *MySQLRepository) RevokeRefreshFamily(
	ctx context.Context,
	userID int64,
	tokenHash, deviceID string,
	at time.Time,
) error {
	if err := validateAuthContext(ctx); err != nil {
		return err
	}
	if userID <= 0 || tokenHash == "" || deviceID == "" || at.IsZero() {
		return ErrInvalidRefreshToken
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin revoke refresh family transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	var storedUserID int64
	var familyID string
	var storedDeviceID string
	err = tx.QueryRowContext(ctx, `
SELECT user_id, family_id, device_id
FROM refresh_tokens
WHERE token_hash = ?
FOR UPDATE`, tokenHash).Scan(&storedUserID, &familyID, &storedDeviceID)
	if errors.Is(err, sql.ErrNoRows) {
		if err := tx.Commit(); err != nil {
			return fmt.Errorf("commit missing refresh revocation: %w", err)
		}
		return nil
	}
	if err != nil {
		return fmt.Errorf("lock refresh family: %w", err)
	}
	if storedUserID != userID || storedDeviceID != deviceID {
		return ErrInvalidRefreshToken
	}
	if err := revokeRefreshFamily(ctx, tx, familyID, at); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit refresh family revocation: %w", err)
	}
	return nil
}

func (r *MySQLRepository) RevokeAllRefreshTokens(ctx context.Context, userID int64, at time.Time) error {
	if err := validateAuthContext(ctx); err != nil {
		return err
	}
	if userID <= 0 || at.IsZero() {
		return ErrInvalidInput
	}
	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin revoke all refresh tokens transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	var storedUserID int64
	err = tx.QueryRowContext(ctx, `
SELECT id
FROM users
WHERE id = ? AND is_deleted = 0
FOR UPDATE`, userID).Scan(&storedUserID)
	if errors.Is(err, sql.ErrNoRows) {
		return user.ErrNotFound
	}
	if err != nil {
		return fmt.Errorf("lock user for refresh revocation: %w", err)
	}
	if _, err := tx.ExecContext(ctx, `
UPDATE refresh_tokens
SET revoked_at = COALESCE(revoked_at, ?)
WHERE user_id = ?`, at, userID); err != nil {
		return fmt.Errorf("revoke all refresh tokens: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit revoke all refresh tokens: %w", err)
	}
	return nil
}

func (r *MySQLRepository) ApplyProfileUpdate(
	ctx context.Context,
	request ApplyProfileUpdateRequest,
) (user.User, error) {
	if err := validateAuthContext(ctx); err != nil {
		return user.User{}, err
	}
	if request.UserID <= 0 {
		return user.User{}, user.ErrNotFound
	}
	if request.Patch.Username != nil && *request.Patch.Username == "" {
		return user.User{}, ErrInvalidInput
	}
	if request.PasswordHash != nil && *request.PasswordHash == "" {
		return user.User{}, ErrInvalidInput
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return user.User{}, fmt.Errorf("begin profile update transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	row := tx.QueryRowContext(ctx, `
SELECT id, public_id, username, password_hash, display_name, avatar_key, grade, created_at, updated_at
FROM users
WHERE id = ? AND is_deleted = 0
FOR UPDATE`, request.UserID)
	account, err := scanAuthUser(row)
	if errors.Is(err, user.ErrNotFound) {
		return user.User{}, user.ErrNotFound
	}
	if err != nil {
		return user.User{}, err
	}

	if request.Patch.Username != nil {
		account.Username = *request.Patch.Username
	}
	if request.Patch.DisplayName != nil {
		account.DisplayName = *request.Patch.DisplayName
	}
	if request.Patch.AvatarKey != nil {
		account.AvatarKey = *request.Patch.AvatarKey
	}
	if request.Patch.Grade != nil {
		account.Grade = *request.Patch.Grade
	}
	if request.PasswordHash != nil {
		account.PasswordHash = *request.PasswordHash
	}
	account.UpdatedAt = request.UpdatedAt
	if account.UpdatedAt.IsZero() {
		account.UpdatedAt = time.Now().UTC()
	}

	if _, err := tx.ExecContext(ctx, `
UPDATE users
SET username = ?, display_name = ?, avatar_key = ?, grade = ?, password_hash = ?, updated_at = ?
WHERE id = ? AND is_deleted = 0`,
		account.Username,
		nullableString(account.DisplayName),
		account.AvatarKey,
		nullableString(account.Grade),
		account.PasswordHash,
		account.UpdatedAt,
		account.ID,
	); err != nil {
		return user.User{}, mapAuthDuplicate(err)
	}
	if request.RevokeAllSessionsAt != nil {
		if _, err := tx.ExecContext(ctx, `
UPDATE refresh_tokens
SET revoked_at = COALESCE(revoked_at, ?)
WHERE user_id = ?`, *request.RevokeAllSessionsAt, account.ID); err != nil {
			return user.User{}, fmt.Errorf("revoke refresh tokens after profile update: %w", err)
		}
	}
	if err := tx.Commit(); err != nil {
		return user.User{}, fmt.Errorf("commit profile update: %w", err)
	}
	return account, nil
}

type authExecer interface {
	ExecContext(context.Context, string, ...any) (sql.Result, error)
}

func insertRefreshToken(
	ctx context.Context,
	execer authExecer,
	refresh RefreshTokenRecord,
	userID int64,
	rotatedFrom *int64,
) (int64, error) {
	if userID <= 0 || refresh.TokenHash == "" || refresh.FamilyID == "" ||
		refresh.DeviceID == "" || refresh.ExpiresAt.IsZero() {
		return 0, ErrInvalidInput
	}
	if refresh.CreatedAt.IsZero() {
		refresh.CreatedAt = time.Now().UTC()
	}
	result, err := execer.ExecContext(ctx, `
INSERT INTO refresh_tokens
    (user_id, device_id, family_id, token_hash, rotated_from, last_used_at, expires_at, revoked_at, created_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		userID,
		refresh.DeviceID,
		refresh.FamilyID,
		refresh.TokenHash,
		nullableInt64(rotatedFrom),
		nullableTime(refresh.LastUsedAt),
		refresh.ExpiresAt,
		nullableTime(refresh.RevokedAt),
		refresh.CreatedAt,
	)
	if err != nil {
		return 0, mapAuthDuplicate(err)
	}
	id, err := result.LastInsertId()
	if err != nil {
		return 0, fmt.Errorf("read refresh token id: %w", err)
	}
	if id <= 0 {
		return 0, errors.New("refresh token id is invalid")
	}
	return id, nil
}

func revokeRefreshFamily(ctx context.Context, tx *sql.Tx, familyID string, at time.Time) error {
	if _, err := tx.ExecContext(ctx, `
UPDATE refresh_tokens
SET revoked_at = COALESCE(revoked_at, ?)
WHERE family_id = ?`, at, familyID); err != nil {
		return fmt.Errorf("revoke refresh family: %w", err)
	}
	return nil
}

type authScanner interface {
	Scan(dest ...any) error
}

func scanAuthUser(scanner authScanner) (user.User, error) {
	var (
		account     user.User
		displayName sql.NullString
		grade       sql.NullString
	)
	err := scanner.Scan(
		&account.ID,
		&account.PublicID,
		&account.Username,
		&account.PasswordHash,
		&displayName,
		&account.AvatarKey,
		&grade,
		&account.CreatedAt,
		&account.UpdatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return user.User{}, user.ErrNotFound
	}
	if err != nil {
		return user.User{}, fmt.Errorf("scan user: %w", err)
	}
	account.DisplayName = displayName.String
	account.Grade = grade.String
	return account, nil
}

func nullableString(value string) any {
	if value == "" {
		return nil
	}
	return value
}

func nullableTime(value *time.Time) any {
	if value == nil {
		return nil
	}
	return *value
}

func nullableInt64(value *int64) any {
	if value == nil {
		return nil
	}
	return *value
}

func mapAuthDuplicate(err error) error {
	var mysqlErr *mysqldriver.MySQLError
	if !errors.As(err, &mysqlErr) || mysqlErr.Number != 1062 {
		return err
	}
	message := strings.ToLower(mysqlErr.Message)
	switch {
	case strings.Contains(message, "uk_users_username"):
		return user.ErrUsernameConflict
	case strings.Contains(message, "uk_users_public_id"),
		strings.Contains(message, "uk_refresh_token_hash"):
		return ErrInvalidInput
	default:
		return ErrInvalidInput
	}
}

func validateAuthContext(ctx context.Context) error {
	if ctx == nil {
		return errors.New("nil context")
	}
	return ctx.Err()
}
