package auth

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
)

var _ Repository = (*MySQLRepo)(nil)

// MySQLRepo 基于单库 cognora 的 refresh_tokens 表实现刷新令牌家族持久化。
type MySQLRepo struct {
	db *database.DB
}

// NewMySQLRepo 构造刷新令牌 MySQL 存储库。
func NewMySQLRepo(db *database.DB) *MySQLRepo {
	return &MySQLRepo{db: db}
}

// CreateToken 持久化一条新的刷新令牌哈希记录。
func (r *MySQLRepo) CreateToken(ctx context.Context, tok RefreshToken) (RefreshToken, error) {
	now := tok.CreatedAt
	if now.IsZero() {
		now = time.Now().UTC()
	}
	res, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO refresh_tokens
    (user_id, device_id, family_id, token_hash, rotated_from, expires_at, created_at)
VALUES (?, ?, ?, ?, ?, ?, ?)`,
		tok.UserID,
		tok.DeviceID,
		tok.FamilyID,
		tok.TokenHash,
		tok.RotatedFrom,
		tok.ExpiresAt,
		now,
	)
	if cognorautil.IsDuplicateKey(err) {
		return RefreshToken{}, apperr.ErrDuplicate
	}
	if err != nil {
		return RefreshToken{}, fmt.Errorf("insert refresh token: %w", err)
	}
	id, err := res.LastInsertId()
	if err != nil {
		return RefreshToken{}, fmt.Errorf("read refresh token id: %w", err)
	}
	tok.ID = uint64(id)
	tok.CreatedAt = now
	return tok, nil
}

// LockTokenByHash 通过 FOR UPDATE 行锁读取刷新令牌，串行化同一设备的并发刷新请求。
func (r *MySQLRepo) LockTokenByHash(ctx context.Context, tokenHash string) (RefreshToken, error) {
	var out RefreshToken
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &out, `
SELECT id, user_id, device_id, family_id, token_hash,
       rotated_from, rotated_to, last_used_at, expires_at, revoked_at, created_at
FROM refresh_tokens
WHERE token_hash = ?
LIMIT 1
FOR UPDATE`, tokenHash)
	if errors.Is(err, sql.ErrNoRows) {
		return RefreshToken{}, apperr.ErrNotFound
	}
	if err != nil {
		return RefreshToken{}, fmt.Errorf("lock refresh token: %w", err)
	}
	return out, nil
}

// MarkRotated 将旧刷新令牌标记为已轮换并指向新令牌 ID。
func (r *MySQLRepo) MarkRotated(ctx context.Context, oldID, newID uint64, at time.Time) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE refresh_tokens
SET rotated_to = ?, last_used_at = ?, revoked_at = ?
WHERE id = ?`, newID, at, at, oldID)
	if err != nil {
		return fmt.Errorf("mark refresh token rotated: %w", err)
	}
	return nil
}

// RevokeFamily 撤销同一设备家族下所有未撤销的刷新令牌。
func (r *MySQLRepo) RevokeFamily(ctx context.Context, familyID string, at time.Time) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE refresh_tokens
SET revoked_at = ?
WHERE family_id = ? AND revoked_at IS NULL`, at, familyID)
	if err != nil {
		return fmt.Errorf("revoke refresh family: %w", err)
	}
	return nil
}

// RevokeAllTokens 撤销用户全部设备上的活跃刷新令牌（用于全端注销与修改密码）。
func (r *MySQLRepo) RevokeAllTokens(ctx context.Context, userID uint64, at time.Time) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE refresh_tokens
SET revoked_at = ?
WHERE user_id = ? AND revoked_at IS NULL`, at, userID)
	if err != nil {
		return fmt.Errorf("revoke all refresh tokens: %w", err)
	}
	return nil
}
