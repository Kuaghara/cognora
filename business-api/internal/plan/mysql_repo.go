package plan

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

type planRow struct {
	ID          uint64    `db:"id"`
	PublicID    string    `db:"public_id"`
	UserID      uint64    `db:"user_id"`
	SpaceID     uint64    `db:"space_id"`
	Title       string    `db:"title"`
	Description string    `db:"description"`
	PlanType    string    `db:"plan_type"`
	StartDate   time.Time `db:"start_date"`
	EndDate     time.Time `db:"end_date"`
	Status      string    `db:"status"`
	Source      string    `db:"source"`
	IsLongTerm  bool      `db:"is_long_term"`
	IsDeleted   bool      `db:"is_deleted"`
	CreatedAt   time.Time `db:"created_at"`
	UpdatedAt   time.Time `db:"updated_at"`
}

// MySQLRepo 基于单库 cognora 的 study_plans 与 plan_tasks 实现持久化。
type MySQLRepo struct {
	db *database.DB
}

// NewMySQLRepo 构造学习计划 MySQL 存储库。
func NewMySQLRepo(db *database.DB) *MySQLRepo {
	return &MySQLRepo{db: db}
}

// CreatePlan 插入计划主记录并回填自增 ID。
func (r *MySQLRepo) CreatePlan(ctx context.Context, item Plan) (Plan, error) {
	res, err := r.db.Conn(ctx).ExecContext(ctx, `
INSERT INTO study_plans
    (public_id, user_id, space_id, title, description, plan_type,
     start_date, end_date, status, source, is_long_term, is_deleted, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)`,
		item.PublicID,
		item.UserID,
		item.SpaceID,
		item.Title,
		item.Description,
		item.PlanType,
		item.StartDate,
		item.EndDate,
		string(item.Status),
		string(item.Source),
		item.IsLongTerm,
		item.CreatedAt,
		item.UpdatedAt,
	)
	if cognorautil.IsDuplicateKey(err) {
		return Plan{}, apperr.ErrDuplicate
	}
	if err != nil {
		return Plan{}, fmt.Errorf("insert study plan: %w", err)
	}
	id, err := res.LastInsertId()
	if err != nil {
		return Plan{}, fmt.Errorf("read plan id: %w", err)
	}
	item.ID = uint64(id)
	return item, nil
}

// GetPlan 按归属用户、空间与计划 publicId 查询计划及有效子任务。
func (r *MySQLRepo) GetPlan(
	ctx context.Context,
	userID, spaceID uint64,
	publicID string,
) (Plan, error) {
	var row planRow
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, `
SELECT id, public_id, user_id, space_id, title, description, plan_type,
       start_date, end_date, status, source, is_long_term, is_deleted, created_at, updated_at
FROM study_plans
WHERE user_id = ? AND space_id = ? AND public_id = ? AND is_deleted = 0
LIMIT 1`, userID, spaceID, publicID)
	if errors.Is(err, sql.ErrNoRows) {
		return Plan{}, apperr.ErrNotFound
	}
	if err != nil {
		return Plan{}, fmt.Errorf("get study plan: %w", err)
	}
	tasks, err := r.listTasksByPlan(ctx, userID, spaceID, row.ID, row.PublicID, row.Status)
	if err != nil {
		return Plan{}, err
	}
	p := row.toModel()
	p.Tasks = tasks
	return p, nil
}

// QueryPlans 按可选时间区间与状态列表动态筛选计划（严格参数化 + sqlx.In）。
func (r *MySQLRepo) QueryPlans(
	ctx context.Context,
	userID, spaceID uint64,
	start, end *time.Time,
	statuses []Status,
	limit int,
) ([]Plan, error) {
	conds := []string{"user_id = ?", "space_id = ?", "is_deleted = 0"}
	args := []any{userID, spaceID}
	if start != nil && end != nil {
		conds = append(conds, "start_date <= ?", "end_date >= ?")
		args = append(args, *end, *start)
	}
	if len(statuses) > 0 {
		strStatuses := make([]string, 0, len(statuses))
		for _, st := range statuses {
			strStatuses = append(strStatuses, string(st))
		}
		conds = append(conds, "status IN (?)")
		args = append(args, strStatuses)
	}
	args = append(args, limit)

	rawQuery := `
SELECT id, public_id, user_id, space_id, title, description, plan_type,
       start_date, end_date, status, source, is_long_term, is_deleted, created_at, updated_at
FROM study_plans
WHERE ` + strings.Join(conds, " AND ") + `
ORDER BY start_date ASC, id ASC
LIMIT ?`

	query, boundArgs, err := sqlx.In(rawQuery, args...)
	if err != nil {
		return nil, fmt.Errorf("expand query plans IN: %w", err)
	}
	var rows []planRow
	if err := sqlx.SelectContext(ctx, r.db.Conn(ctx), &rows, query, boundArgs...); err != nil {
		return nil, fmt.Errorf("query plans: %w", err)
	}
	out := make([]Plan, 0, len(rows))
	for _, row := range rows {
		p := row.toModel()
		tasks, tErr := r.listTasksByPlan(ctx, userID, spaceID, row.ID, row.PublicID, row.Status)
		if tErr != nil {
			return nil, tErr
		}
		p.Tasks = tasks
		out = append(out, p)
	}
	return out, nil
}

// UpdatePlan 更新计划主字段。
func (r *MySQLRepo) UpdatePlan(ctx context.Context, item Plan) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE study_plans
SET title = ?, description = ?, plan_type = ?, start_date = ?, end_date = ?,
    status = ?, is_long_term = ?, updated_at = ?
WHERE id = ? AND user_id = ? AND space_id = ? AND is_deleted = 0`,
		item.Title, item.Description, item.PlanType, item.StartDate, item.EndDate,
		string(item.Status), item.IsLongTerm, item.UpdatedAt,
		item.ID, item.UserID, item.SpaceID,
	)
	if err != nil {
		return fmt.Errorf("update study plan: %w", err)
	}
	return nil
}

// SoftDeletePlan 软删除学习计划主记录。
func (r *MySQLRepo) SoftDeletePlan(
	ctx context.Context,
	userID, spaceID, planID uint64,
	at time.Time,
) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE study_plans
SET is_deleted = 1, deleted_at = ?, updated_at = ?
WHERE id = ? AND user_id = ? AND space_id = ? AND is_deleted = 0`,
		at, at, planID, userID, spaceID,
	)
	if err != nil {
		return fmt.Errorf("soft delete study plan: %w", err)
	}
	return nil
}

func (p planRow) toModel() Plan {
	return Plan{
		ID:          p.ID,
		PublicID:    p.PublicID,
		UserID:      p.UserID,
		SpaceID:     p.SpaceID,
		Title:       p.Title,
		Description: p.Description,
		PlanType:    p.PlanType,
		StartDate:   NormalizeDate(p.StartDate),
		EndDate:     NormalizeDate(p.EndDate),
		Status:      Status(p.Status),
		Source:      Source(p.Source),
		IsLongTerm:  p.IsLongTerm,
		IsDeleted:   p.IsDeleted,
		CreatedAt:   p.CreatedAt,
		UpdatedAt:   p.UpdatedAt,
	}
}
