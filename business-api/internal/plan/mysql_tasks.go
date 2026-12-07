package plan

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

type taskRow struct {
	ID              uint64         `db:"id"`
	PublicID        string         `db:"public_id"`
	UserID          uint64         `db:"user_id"`
	SpaceID         uint64         `db:"space_id"`
	PlanID          uint64         `db:"plan_id"`
	PlanPublicID    string         `db:"plan_public_id"`
	Title           string         `db:"title"`
	TaskDate        time.Time      `db:"task_date"`
	StartTime       sql.NullString `db:"start_time"`
	EndTime         sql.NullString `db:"end_time"`
	DurationMinutes sql.NullInt64  `db:"duration_minutes"`
	TaskType        string         `db:"task_type"`
	Note            string         `db:"note"`
	Status          string         `db:"status"`
	IsCompleted     bool           `db:"is_completed"`
	PlanStatus      string         `db:"plan_status"`
	IsDeleted       bool           `db:"is_deleted"`
	CreatedAt       time.Time      `db:"created_at"`
	UpdatedAt       time.Time      `db:"updated_at"`
}

type taskInsertRow struct {
	PublicID        string         `db:"public_id"`
	UserID          uint64         `db:"user_id"`
	SpaceID         uint64         `db:"space_id"`
	PlanID          uint64         `db:"plan_id"`
	Title           string         `db:"title"`
	TaskDate        time.Time      `db:"task_date"`
	StartTime       sql.NullString `db:"start_time"`
	EndTime         sql.NullString `db:"end_time"`
	DurationMinutes sql.NullInt64  `db:"duration_minutes"`
	TaskType        string         `db:"task_type"`
	Note            string         `db:"note"`
	Status          string         `db:"status"`
	IsCompleted     bool           `db:"is_completed"`
	CreatedAt       time.Time      `db:"created_at"`
	UpdatedAt       time.Time      `db:"updated_at"`
}

// InsertTasksBatch 使用 sqlx.NamedExecContext 批量写入同构子任务，严禁循环单条执行。
func (r *MySQLRepo) InsertTasksBatch(ctx context.Context, tasks []Task) error {
	if len(tasks) == 0 {
		return nil
	}
	rows := make([]taskInsertRow, 0, len(tasks))
	for _, tk := range tasks {
		row := taskInsertRow{
			PublicID:    tk.PublicID,
			UserID:      tk.UserID,
			SpaceID:     tk.SpaceID,
			PlanID:      tk.PlanID,
			Title:       tk.Title,
			TaskDate:    tk.TaskDateOrDate(),
			TaskType:    tk.Type,
			Note:        tk.Note,
			Status:      string(tk.Status),
			IsCompleted: tk.IsCompleted,
			CreatedAt:   tk.CreatedAt,
			UpdatedAt:   tk.UpdatedAt,
		}
		if tk.StartTime != "" {
			row.StartTime = sql.NullString{String: tk.StartTime, Valid: true}
		}
		if tk.EndTime != "" {
			row.EndTime = sql.NullString{String: tk.EndTime, Valid: true}
		}
		if tk.DurationMinutes != nil {
			row.DurationMinutes = sql.NullInt64{Int64: int64(*tk.DurationMinutes), Valid: true}
		}
		rows = append(rows, row)
	}
	_, err := sqlx.NamedExecContext(ctx, r.db.Conn(ctx), `
INSERT INTO plan_tasks
    (public_id, user_id, space_id, plan_id, title, task_date,
     start_time, end_time, duration_minutes, task_type, note,
     status, is_completed, is_deleted, created_at, updated_at)
VALUES
    (:public_id, :user_id, :space_id, :plan_id, :title, :task_date,
     :start_time, :end_time, :duration_minutes, :task_type, :note,
     :status, :is_completed, 0, :created_at, :updated_at)`, rows)
	if cognorautil.IsDuplicateKey(err) {
		return apperr.ErrDuplicate
	}
	if err != nil {
		return fmt.Errorf("batch insert plan tasks: %w", err)
	}
	return nil
}

func (r *MySQLRepo) listTasksByPlan(
	ctx context.Context,
	userID, spaceID, planID uint64,
	planPublicID, planStatus string,
) ([]Task, error) {
	var rows []taskRow
	err := sqlx.SelectContext(ctx, r.db.Conn(ctx), &rows, `
SELECT id, public_id, user_id, space_id, plan_id, title, task_date,
       start_time, end_time, duration_minutes, task_type, note,
       status, is_completed, is_deleted, created_at, updated_at
FROM plan_tasks
WHERE user_id = ? AND space_id = ? AND plan_id = ? AND is_deleted = 0
ORDER BY task_date ASC, start_time ASC, id ASC
LIMIT 200`, userID, spaceID, planID)
	if err != nil {
		return nil, fmt.Errorf("list tasks by plan: %w", err)
	}
	out := make([]Task, 0, len(rows))
	for _, row := range rows {
		row.PlanPublicID = planPublicID
		row.PlanStatus = planStatus
		out = append(out, row.toModel())
	}
	return out, nil
}

// ListWeekTasks 查询指定日期区间内未删除计划下的有效任务。
func (r *MySQLRepo) ListWeekTasks(
	ctx context.Context,
	userID, spaceID uint64,
	start, end time.Time,
) ([]Task, error) {
	var rows []taskRow
	err := sqlx.SelectContext(ctx, r.db.Conn(ctx), &rows, `
SELECT t.id, t.public_id, t.user_id, t.space_id, t.plan_id,
       p.public_id AS plan_public_id, t.title, t.task_date,
       t.start_time, t.end_time, t.duration_minutes, t.task_type, t.note,
       t.status, t.is_completed, p.status AS plan_status, t.is_deleted,
       t.created_at, t.updated_at
FROM plan_tasks AS t
JOIN study_plans AS p ON p.id = t.plan_id AND p.user_id = t.user_id AND p.space_id = t.space_id
WHERE t.user_id = ? AND t.space_id = ? AND t.is_deleted = 0 AND p.is_deleted = 0
  AND t.task_date >= ? AND t.task_date <= ?
ORDER BY t.task_date ASC, t.start_time ASC, t.id ASC
LIMIT 500`, userID, spaceID, start, end)
	if err != nil {
		return nil, fmt.Errorf("list week tasks: %w", err)
	}
	out := make([]Task, 0, len(rows))
	for _, row := range rows {
		out = append(out, row.toModel())
	}
	return out, nil
}

// SoftDeletePlanTasks 软删除指定计划下的全部活跃子任务。
func (r *MySQLRepo) SoftDeletePlanTasks(
	ctx context.Context,
	userID, spaceID, planID uint64,
	at time.Time,
) error {
	_, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE plan_tasks
SET is_deleted = 1, deleted_at = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND plan_id = ? AND is_deleted = 0`,
		at, at, userID, spaceID, planID,
	)
	if err != nil {
		return fmt.Errorf("soft delete plan tasks: %w", err)
	}
	return nil
}

// ResolveTaskPlan 根据任务 publicId 反查所属计划的 publicId。
func (r *MySQLRepo) ResolveTaskPlan(
	ctx context.Context,
	userID, spaceID uint64,
	taskPublicID string,
) (string, error) {
	var planPublicID string
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &planPublicID, `
SELECT p.public_id
FROM plan_tasks AS t
JOIN study_plans AS p ON p.id = t.plan_id AND p.user_id = t.user_id AND p.space_id = t.space_id
WHERE t.user_id = ? AND t.space_id = ? AND t.public_id = ?
  AND t.is_deleted = 0 AND p.is_deleted = 0
LIMIT 1`, userID, spaceID, taskPublicID)
	if errors.Is(err, sql.ErrNoRows) {
		return "", apperr.ErrNotFound
	}
	if err != nil {
		return "", fmt.Errorf("resolve task plan: %w", err)
	}
	return planPublicID, nil
}

// UpdateTaskStatus 同步更新单任务的完成标记与状态字段并返回更新后的任务。
func (r *MySQLRepo) UpdateTaskStatus(
	ctx context.Context,
	userID, spaceID, planID uint64,
	taskPublicID string,
	completed bool,
	status Status,
	at time.Time,
) (Task, error) {
	if _, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE plan_tasks
SET is_completed = ?, status = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND plan_id = ? AND public_id = ? AND is_deleted = 0`,
		completed, string(status), at, userID, spaceID, planID, taskPublicID,
	); err != nil {
		return Task{}, fmt.Errorf("update task status: %w", err)
	}
	var row taskRow
	err := sqlx.GetContext(ctx, r.db.Conn(ctx), &row, `
SELECT t.id, t.public_id, t.user_id, t.space_id, t.plan_id,
       p.public_id AS plan_public_id, t.title, t.task_date,
       t.start_time, t.end_time, t.duration_minutes, t.task_type, t.note,
       t.status, t.is_completed, p.status AS plan_status, t.is_deleted,
       t.created_at, t.updated_at
FROM plan_tasks AS t
JOIN study_plans AS p ON p.id = t.plan_id AND p.user_id = t.user_id AND p.space_id = t.space_id
WHERE t.user_id = ? AND t.space_id = ? AND t.plan_id = ? AND t.public_id = ?
  AND t.is_deleted = 0 AND p.is_deleted = 0
LIMIT 1`, userID, spaceID, planID, taskPublicID)
	if errors.Is(err, sql.ErrNoRows) {
		return Task{}, apperr.ErrNotFound
	}
	if err != nil {
		return Task{}, fmt.Errorf("reload updated task: %w", err)
	}
	return row.toModel(), nil
}

// SoftDeleteTask 软删除指定计划下的单条任务。
func (r *MySQLRepo) SoftDeleteTask(
	ctx context.Context,
	userID, spaceID, planID uint64,
	taskPublicID string,
	at time.Time,
) error {
	res, err := r.db.Conn(ctx).ExecContext(ctx, `
UPDATE plan_tasks
SET is_deleted = 1, deleted_at = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND plan_id = ? AND public_id = ? AND is_deleted = 0`,
		at, at, userID, spaceID, planID, taskPublicID,
	)
	if err != nil {
		return fmt.Errorf("soft delete task: %w", err)
	}
	affected, err := res.RowsAffected()
	if err != nil {
		return fmt.Errorf("read deleted task rows: %w", err)
	}
	if affected == 0 {
		return apperr.ErrNotFound
	}
	return nil
}

// TaskDateOrDate 返回归一化后的任务日期。
func (t Task) TaskDateOrDate() time.Time { return NormalizeDate(t.Date) }

func (t taskRow) toModel() Task {
	var dur *int
	if t.DurationMinutes.Valid {
		v := int(t.DurationMinutes.Int64)
		dur = &v
	}
	return Task{
		ID:              t.ID,
		PublicID:        t.PublicID,
		PlanID:          t.PlanID,
		PlanPublicID:    t.PlanPublicID,
		UserID:          t.UserID,
		SpaceID:         t.SpaceID,
		Title:           t.Title,
		Date:            NormalizeDate(t.TaskDate),
		StartTime:       t.StartTime.String,
		EndTime:         t.EndTime.String,
		DurationMinutes: dur,
		Type:            t.TaskType,
		Note:            t.Note,
		Status:          Status(t.Status),
		IsCompleted:     t.IsCompleted,
		PlanStatus:      Status(t.PlanStatus),
		IsDeleted:       t.IsDeleted,
		CreatedAt:       t.CreatedAt,
		UpdatedAt:       t.UpdatedAt,
	}
}
