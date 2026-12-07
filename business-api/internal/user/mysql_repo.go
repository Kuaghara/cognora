package user

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
)

var _ Repository = (*MySQLRepo)(nil)

const userSelectCols = `
SELECT id, public_id, username, password_hash,
       COALESCE(display_name, '') AS display_name,
       avatar_key,
       COALESCE(grade, '') AS grade,
       is_deleted, created_at, updated_at
FROM users`

// MySQLRepo 基于单库 cognora 的 users 表实现用户存储。
type MySQLRepo struct {
	db *database.DB
}

// NewMySQLRepo 构造用户 MySQL 存储库。
func NewMySQLRepo(db *database.DB) *MySQLRepo {
	return &MySQLRepo{db: db}
}

// Create 插入新用户并回填数据库自增 ID；用户名或 public_id 冲突转译为 apperr.ErrDuplicate。
func (r *MySQLRepo) Create(ctx context.Context, account User) (User, error) {
	now := account.CreatedAt
	if now.IsZero() {
		now = time.Now().UTC()
	}
	if account.AvatarKey == "" {
		account.AvatarKey = DefaultAvatarKey
	}
	res, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO users
    (public_id, username, password_hash, display_name, avatar_key, grade, is_deleted, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?)`,
		account.PublicID,
		account.Username,
		account.PasswordHash,
		nullableText(account.DisplayName),
		account.AvatarKey,
		nullableText(account.Grade),
		now,
		now,
	)
	if cognorautil.IsDuplicateKey(err) {
		return User{}, apperr.ErrDuplicate
	}
	if err != nil {
		return User{}, fmt.Errorf("insert user: %w", err)
	}
	lastID, err := res.LastInsertId()
	if err != nil {
		return User{}, fmt.Errorf("read user insert id: %w", err)
	}
	account.ID = uint64(lastID)
	account.CreatedAt = now
	account.UpdatedAt = now
	return account, nil
}

// FindByID 按内部主键查询未删除用户。
func (r *MySQLRepo) FindByID(ctx context.Context, id uint64) (User, error) {
	return r.findOne(ctx, userSelectCols+` WHERE id = ? AND is_deleted = 0 LIMIT 1`, id)
}

// FindByPublicID 按对外 public_id 查询未删除用户。
func (r *MySQLRepo) FindByPublicID(ctx context.Context, publicID string) (User, error) {
	return r.findOne(ctx, userSelectCols+` WHERE public_id = ? AND is_deleted = 0 LIMIT 1`, publicID)
}

// FindByUsername 按规范化用户名查询未删除用户。
func (r *MySQLRepo) FindByUsername(ctx context.Context, username string) (User, error) {
	return r.findOne(ctx, userSelectCols+` WHERE username = ? AND is_deleted = 0 LIMIT 1`, username)
}

func (r *MySQLRepo) findOne(ctx context.Context, query string, arg any) (User, error) {
	var out User
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &out, query, arg)
	if errors.Is(err, sql.ErrNoRows) {
		return User{}, apperr.ErrNotFound
	}
	if err != nil {
		return User{}, fmt.Errorf("query user: %w", err)
	}
	return out, nil
}

// UpdateProfile 按显式传入的非空字段增量更新用户资料。
func (r *MySQLRepo) UpdateProfile(
	ctx context.Context,
	id uint64,
	patch Patch,
	at time.Time,
) (User, error) {
	sets := make([]string, 0, 5)
	args := make([]any, 0, 6)
	if patch.Username != nil {
		sets = append(sets, "username = ?")
		args = append(args, *patch.Username)
	}
	if patch.DisplayName != nil {
		sets = append(sets, "display_name = ?")
		args = append(args, nullableText(*patch.DisplayName))
	}
	if patch.AvatarKey != nil {
		sets = append(sets, "avatar_key = ?")
		args = append(args, *patch.AvatarKey)
	}
	if patch.Grade != nil {
		sets = append(sets, "grade = ?")
		args = append(args, nullableText(*patch.Grade))
	}
	if len(sets) == 0 {
		return r.FindByID(ctx, id)
	}
	sets = append(sets, "updated_at = ?")
	args = append(args, at, id)

	query := "UPDATE users SET " + strings.Join(sets, ", ") + " WHERE id = ? AND is_deleted = 0"
	res, err := r.db.Conn(ctx).ExecContext(ctx, query, args...)
	if cognorautil.IsDuplicateKey(err) {
		return User{}, apperr.ErrDuplicate
	}
	if err != nil {
		return User{}, fmt.Errorf("update user profile: %w", err)
	}
	rows, err := res.RowsAffected()
	if err != nil {
		return User{}, fmt.Errorf("read user update rows: %w", err)
	}
	if rows == 0 {
		return User{}, apperr.ErrNotFound
	}
	return r.FindByID(ctx, id)
}

// UpdatePassword 更新用户 BCrypt 密码哈希。
func (r *MySQLRepo) UpdatePassword(
	ctx context.Context,
	id uint64,
	passwordHash string,
	at time.Time,
) error {
	res, err := r.db.Conn(ctx).ExecContext(
		ctx,
		"UPDATE users SET password_hash = ?, updated_at = ? WHERE id = ? AND is_deleted = 0",
		passwordHash,
		at,
		id,
	)
	if err != nil {
		return fmt.Errorf("update user password: %w", err)
	}
	rows, err := res.RowsAffected()
	if err != nil {
		return fmt.Errorf("read password update rows: %w", err)
	}
	if rows == 0 {
		return apperr.ErrNotFound
	}
	return nil
}

func nullableText(val string) any {
	if val == "" {
		return nil
	}
	return val
}
