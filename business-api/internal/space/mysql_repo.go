package space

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

const spaceSelectCols = `
SELECT id, public_id, user_id, name, template_type,
       COALESCE(goal, '') AS goal,
       target_date,
       COALESCE(description, '') AS description,
       is_active, is_deleted, created_at, updated_at
FROM learning_spaces`

// MySQLRepo 基于单库 cognora 的学习空间相关表实现持久化。
type MySQLRepo struct {
	db *database.DB
}

// NewMySQLRepo 构造学习空间 MySQL 存储库。
func NewMySQLRepo(db *database.DB) *MySQLRepo {
	return &MySQLRepo{db: db}
}

// ListByUser 查询用户全部未删除的学习空间。
func (r *MySQLRepo) ListByUser(ctx context.Context, userID uint64) ([]Space, error) {
	var items []Space
	err := sqlx.SelectContext(ctx, r.db.Conn(ctx), &items, spaceSelectCols+`
WHERE user_id = ? AND is_deleted = 0
ORDER BY updated_at DESC, id DESC
LIMIT 100`, userID)
	if err != nil {
		return nil, fmt.Errorf("list spaces: %w", err)
	}
	return items, nil
}

// FindActive 查询用户当前唯一激活的学习空间。
func (r *MySQLRepo) FindActive(ctx context.Context, userID uint64) (Space, error) {
	var out Space
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &out, spaceSelectCols+`
WHERE user_id = ? AND is_deleted = 0 AND is_active = 1
LIMIT 1`, userID)
	if errors.Is(err, sql.ErrNoRows) {
		return Space{}, apperr.ErrNotFound
	}
	if err != nil {
		return Space{}, fmt.Errorf("find active space: %w", err)
	}
	return out, nil
}

// FindByPublicID 按归属用户与对外 publicId 查询空间，可选加 FOR UPDATE 行锁。
func (r *MySQLRepo) FindByPublicID(
	ctx context.Context,
	userID uint64,
	publicID string,
	forUpdate bool,
) (Space, error) {
	q := spaceSelectCols + ` WHERE user_id = ? AND public_id = ? AND is_deleted = 0 LIMIT 1`
	if forUpdate {
		q += " FOR UPDATE"
	}
	var out Space
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &out, q, userID, publicID)
	if errors.Is(err, sql.ErrNoRows) {
		return Space{}, apperr.ErrNotFound
	}
	if err != nil {
		return Space{}, fmt.Errorf("find space by public id: %w", err)
	}
	return out, nil
}

// DeactivateAll 取消用户当前已激活空间，以维持 active_user_id 唯一约束。
func (r *MySQLRepo) DeactivateAll(ctx context.Context, userID uint64, at time.Time) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE learning_spaces
SET is_active = 0, updated_at = ?
WHERE user_id = ? AND is_deleted = 0 AND is_active = 1`, at, userID)
	if err != nil {
		return fmt.Errorf("deactivate spaces: %w", err)
	}
	return nil
}

// Create 插入新学习空间并返回数据库自增 ID。
func (r *MySQLRepo) Create(ctx context.Context, item Space) (Space, error) {
	res, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO learning_spaces
    (public_id, user_id, name, template_type, goal, target_date, description,
     is_active, is_deleted, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)`,
		item.PublicID,
		item.UserID,
		item.Name,
		item.TemplateType,
		nullableStr(item.Goal),
		item.TargetDate,
		nullableStr(item.Description),
		item.IsActive,
		item.CreatedAt,
		item.UpdatedAt,
	)
	if cognorautil.IsDuplicateKey(err) {
		return Space{}, apperr.ErrDuplicate
	}
	if err != nil {
		return Space{}, fmt.Errorf("insert space: %w", err)
	}
	id, err := res.LastInsertId()
	if err != nil {
		return Space{}, fmt.Errorf("read space id: %w", err)
	}
	item.ID = uint64(id)
	return item, nil
}

// Update 更新学习空间元数据与考试目标日期。
func (r *MySQLRepo) Update(ctx context.Context, item Space) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE learning_spaces
SET name = ?, template_type = ?, goal = ?, target_date = ?, description = ?, updated_at = ?
WHERE id = ? AND user_id = ? AND is_deleted = 0`,
		item.Name,
		item.TemplateType,
		nullableStr(item.Goal),
		item.TargetDate,
		nullableStr(item.Description),
		item.UpdatedAt,
		item.ID,
		item.UserID,
	)
	if err != nil {
		return fmt.Errorf("update space: %w", err)
	}
	return nil
}

// SoftDelete 软删除学习空间并同步取消激活态（满足 chk_spaces_not_active_deleted）。
func (r *MySQLRepo) SoftDelete(ctx context.Context, userID, spaceID uint64, at time.Time) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE learning_spaces
SET is_active = 0, is_deleted = 1, deleted_at = ?, updated_at = ?
WHERE id = ? AND user_id = ? AND is_deleted = 0`, at, at, spaceID, userID)
	if err != nil {
		return fmt.Errorf("soft delete space: %w", err)
	}
	return nil
}

// SetActive 将指定空间置为激活状态。
func (r *MySQLRepo) SetActive(ctx context.Context, userID, spaceID uint64, at time.Time) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE learning_spaces
SET is_active = 1, updated_at = ?
WHERE id = ? AND user_id = ? AND is_deleted = 0`, at, spaceID, userID)
	if cognorautil.IsDuplicateKey(err) {
		return apperr.ErrDuplicate
	}
	if err != nil {
		return fmt.Errorf("activate space: %w", err)
	}
	return nil
}

func nullableStr(val string) any {
	if val == "" {
		return nil
	}
	return val
}
