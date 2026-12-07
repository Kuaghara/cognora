package plan

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"
	"time"

	mysqldriver "github.com/go-sql-driver/mysql"
)

var _ Repository = (*MySQLRepository)(nil)

const planSelect = `
SELECT
    p.public_id, u.public_id, s.public_id, p.title, p.description,
    p.plan_type, p.start_date, p.end_date, p.status, p.source, p.is_long_term,
    p.created_at, p.updated_at, p.is_deleted,
    t.public_id, t.title, t.task_date, t.start_time, t.end_time,
    t.task_type, t.note, t.is_completed
FROM study_plans AS p
JOIN users AS u ON u.id = p.user_id
JOIN learning_spaces AS s ON s.id = p.space_id AND s.user_id = p.user_id
LEFT JOIN plan_tasks AS t
    ON t.user_id = p.user_id
   AND t.space_id = p.space_id
   AND t.plan_id = p.id`

// MySQLRepository persists plans and their daily tasks in business_db.
type MySQLRepository struct {
	db *sql.DB
}

// NewMySQLRepository creates a MySQL-backed plan repository.
func NewMySQLRepository(db *sql.DB) (*MySQLRepository, error) {
	if db == nil {
		return nil, errors.New("plan database is required")
	}
	return &MySQLRepository{db: db}, nil
}

func (r *MySQLRepository) ResolveActiveSpaceID(
	ctx context.Context,
	actorUserID string,
) (string, error) {
	if err := validateRepoContext(ctx); err != nil {
		return "", err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return "", err
	}
	var spaceID string
	err = r.db.QueryRowContext(ctx, `
SELECT s.public_id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.is_active = 1 AND s.is_deleted = 0`,
		actor,
	).Scan(&spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrNoActiveSpace
	}
	if err != nil {
		return "", fmt.Errorf("resolve active plan space: %w", err)
	}
	return spaceID, nil
}

func (r *MySQLRepository) CreatePlan(
	ctx context.Context,
	actorUserID, spaceID string,
	item Plan,
) (Plan, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Plan{}, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Plan{}, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return Plan{}, err
	}
	if item.UserID != actor || item.SpaceID != space {
		return Plan{}, ErrPlanNotFound
	}
	if !validPublicID(item.PublicID) {
		return Plan{}, ErrInvalidPlanID
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return Plan{}, fmt.Errorf("begin create plan transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, internalSpaceID, err := lockActiveSpace(ctx, tx, actor, space)
	if errors.Is(err, sql.ErrNoRows) {
		return Plan{}, ErrNoActiveSpace
	}
	if err != nil {
		return Plan{}, err
	}

	result, err := tx.ExecContext(ctx, `
INSERT INTO study_plans
    (public_id, user_id, space_id, title, description, plan_type,
     start_date, end_date, status, source, is_long_term, created_at, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		item.PublicID,
		userID,
		internalSpaceID,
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
	if err != nil {
		return Plan{}, mapPlanDuplicate(err)
	}
	internalPlanID, err := result.LastInsertId()
	if err != nil {
		return Plan{}, fmt.Errorf("read created plan id: %w", err)
	}
	if err := insertTasks(ctx, tx, userID, internalSpaceID, internalPlanID, item.Tasks); err != nil {
		return Plan{}, err
	}
	if err := tx.Commit(); err != nil {
		return Plan{}, fmt.Errorf("commit create plan transaction: %w", err)
	}
	return clonePlan(item), nil
}

func (r *MySQLRepository) ListWeekPlans(
	ctx context.Context,
	actorUserID, spaceID string,
	weekStart, weekEnd time.Time,
) ([]Plan, error) {
	if err := validateRepoContext(ctx); err != nil {
		return nil, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return nil, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return nil, err
	}
	start, err := normalizeDate(weekStart)
	if err != nil {
		return nil, ErrInvalidWeekStart
	}
	end, err := normalizeDate(weekEnd)
	if err != nil || end.Before(start) {
		return nil, ErrInvalidWeekStart
	}

	rows, err := r.db.QueryContext(ctx, planSelect+`
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND p.is_deleted = 0
  AND p.start_date <= ? AND p.end_date >= ?
ORDER BY p.start_date ASC, p.public_id ASC, t.task_date ASC, t.start_time ASC, t.id ASC`,
		actor, space, end, start,
	)
	if err != nil {
		return nil, fmt.Errorf("list week plans: %w", err)
	}
	defer rows.Close()
	items, err := scanPlans(rows)
	if err != nil {
		return nil, err
	}
	return items, nil
}

func (r *MySQLRepository) GetPlan(
	ctx context.Context,
	actorUserID, spaceID, planPublicID string,
) (Plan, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Plan{}, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Plan{}, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return Plan{}, err
	}
	publicID, err := normalizePlanID(planPublicID)
	if err != nil {
		return Plan{}, err
	}
	rows, err := r.db.QueryContext(ctx, planSelect+`
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND p.public_id = ? AND p.is_deleted = 0
ORDER BY t.task_date ASC, t.start_time ASC, t.id ASC`,
		actor, space, publicID,
	)
	if err != nil {
		return Plan{}, fmt.Errorf("get plan: %w", err)
	}
	defer rows.Close()
	items, err := scanPlans(rows)
	if err != nil {
		return Plan{}, err
	}
	if len(items) == 0 {
		return Plan{}, ErrPlanNotFound
	}
	return items[0], nil
}

func (r *MySQLRepository) UpdatePlan(
	ctx context.Context,
	actorUserID, spaceID string,
	item Plan,
	replaceTasks bool,
) (Plan, error) {
	if err := validateRepoContext(ctx); err != nil {
		return Plan{}, err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Plan{}, err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return Plan{}, err
	}
	if item.UserID != actor || item.SpaceID != space || !validPublicID(item.PublicID) {
		return Plan{}, ErrPlanNotFound
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return Plan{}, fmt.Errorf("begin update plan transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, internalSpaceID, internalPlanID, err := lockPlanIdentity(ctx, tx, actor, space, item.PublicID)
	if errors.Is(err, sql.ErrNoRows) {
		return Plan{}, ErrPlanNotFound
	}
	if err != nil {
		return Plan{}, err
	}
	result, err := tx.ExecContext(ctx, `
UPDATE study_plans
SET title = ?, description = ?, plan_type = ?, start_date = ?, end_date = ?,
    status = ?, is_long_term = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND id = ? AND is_deleted = 0`,
		item.Title,
		item.Description,
		item.PlanType,
		item.StartDate,
		item.EndDate,
		string(item.Status),
		item.IsLongTerm,
		item.UpdatedAt,
		userID,
		internalSpaceID,
		internalPlanID,
	)
	if err != nil {
		return Plan{}, fmt.Errorf("update plan: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return Plan{}, fmt.Errorf("read updated plan rows: %w", err)
	}
	if affected == 0 {
		return Plan{}, ErrPlanNotFound
	}

	if replaceTasks {
		if _, err := tx.ExecContext(ctx, `
DELETE FROM plan_tasks
WHERE user_id = ? AND space_id = ? AND plan_id = ?`,
			userID, internalSpaceID, internalPlanID,
		); err != nil {
			return Plan{}, fmt.Errorf("delete replaced plan tasks: %w", err)
		}
		if err := insertTasks(ctx, tx, userID, internalSpaceID, internalPlanID, item.Tasks); err != nil {
			return Plan{}, err
		}
	}
	if err := tx.Commit(); err != nil {
		return Plan{}, fmt.Errorf("commit update plan transaction: %w", err)
	}
	return clonePlan(item), nil
}

func (r *MySQLRepository) SoftDeletePlan(
	ctx context.Context,
	actorUserID, spaceID, planPublicID string,
	deletedAt time.Time,
) error {
	if err := validateRepoContext(ctx); err != nil {
		return err
	}
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return err
	}
	space, err := normalizeSpaceID(spaceID)
	if err != nil {
		return err
	}
	publicID, err := normalizePlanID(planPublicID)
	if err != nil {
		return err
	}

	tx, err := r.db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("begin delete plan transaction: %w", err)
	}
	defer func() { _ = tx.Rollback() }()

	userID, internalSpaceID, internalPlanID, err := lockPlanIdentity(ctx, tx, actor, space, publicID)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrPlanNotFound
	}
	if err != nil {
		return err
	}
	result, err := tx.ExecContext(ctx, `
UPDATE study_plans
SET is_deleted = 1, deleted_at = ?, updated_at = ?
WHERE user_id = ? AND space_id = ? AND id = ? AND is_deleted = 0`,
		deletedAt,
		deletedAt,
		userID,
		internalSpaceID,
		internalPlanID,
	)
	if err != nil {
		return fmt.Errorf("soft delete plan: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("read deleted plan rows: %w", err)
	}
	if affected == 0 {
		return ErrPlanNotFound
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("commit delete plan transaction: %w", err)
	}
	return nil
}

func scanPlans(rows *sql.Rows) ([]Plan, error) {
	result := make([]Plan, 0)
	indexByPublicID := make(map[string]int)
	for rows.Next() {
		var (
			item            Plan
			taskPublicID    sql.NullString
			taskTitle       sql.NullString
			taskDate        sql.NullTime
			taskStart       sql.NullString
			taskEnd         sql.NullString
			taskType        sql.NullString
			taskNote        sql.NullString
			taskIsCompleted sql.NullBool
		)
		err := rows.Scan(
			&item.PublicID,
			&item.UserID,
			&item.SpaceID,
			&item.Title,
			&item.Description,
			&item.PlanType,
			&item.StartDate,
			&item.EndDate,
			&item.Status,
			&item.Source,
			&item.IsLongTerm,
			&item.CreatedAt,
			&item.UpdatedAt,
			&item.IsDeleted,
			&taskPublicID,
			&taskTitle,
			&taskDate,
			&taskStart,
			&taskEnd,
			&taskType,
			&taskNote,
			&taskIsCompleted,
		)
		if err != nil {
			return nil, fmt.Errorf("scan plan: %w", err)
		}
		index, exists := indexByPublicID[item.PublicID]
		if !exists {
			result = append(result, item)
			index = len(result) - 1
			indexByPublicID[item.PublicID] = index
		}
		if taskPublicID.Valid {
			startTime, timeErr := normalizeNullableClock(taskStart)
			if timeErr != nil {
				return nil, timeErr
			}
			endTime, timeErr := normalizeNullableClock(taskEnd)
			if timeErr != nil {
				return nil, timeErr
			}
			result[index].Tasks = append(result[index].Tasks, Task{
				PublicID:     taskPublicID.String,
				PlanPublicID: item.PublicID,
				Title:        taskTitle.String,
				Date:         dateOnly(taskDate.Time),
				StartTime:    startTime,
				EndTime:      endTime,
				Type:         taskType.String,
				Note:         taskNote.String,
				IsCompleted:  taskIsCompleted.Bool,
			})
		}
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate plans: %w", err)
	}
	return result, nil
}

func insertTasks(
	ctx context.Context,
	tx *sql.Tx,
	userID, spaceID, planID int64,
	tasks []Task,
) error {
	for _, task := range tasks {
		if !validPublicID(task.PublicID) {
			return ErrInvalidTask
		}
		_, err := tx.ExecContext(ctx, `
INSERT INTO plan_tasks
    (public_id, user_id, space_id, plan_id, title, task_date,
     start_time, end_time, task_type, note, is_completed)
VALUES (?, ?, ?, ?, ?, ?, NULLIF(?, ''), NULLIF(?, ''), ?, ?, ?)`,
			task.PublicID,
			userID,
			spaceID,
			planID,
			task.Title,
			task.Date,
			task.StartTime,
			task.EndTime,
			task.Type,
			task.Note,
			task.IsCompleted,
		)
		if err != nil {
			return mapPlanDuplicate(err)
		}
	}
	return nil
}

func lockActiveSpace(
	ctx context.Context,
	tx *sql.Tx,
	actorUserID, spacePublicID string,
) (int64, int64, error) {
	var userID int64
	var spaceID int64
	err := tx.QueryRowContext(ctx, `
SELECT u.id, s.id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
FOR UPDATE`, actorUserID, spacePublicID).Scan(&userID, &spaceID)
	return userID, spaceID, err
}

func lockPlanIdentity(
	ctx context.Context,
	tx *sql.Tx,
	actorUserID, spacePublicID, planPublicID string,
) (int64, int64, int64, error) {
	var userID int64
	var spaceID int64
	var planID int64
	err := tx.QueryRowContext(ctx, `
SELECT u.id, s.id, p.id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
JOIN study_plans AS p ON p.user_id = u.id AND p.space_id = s.id
WHERE u.public_id = ? AND u.is_deleted = 0
  AND s.public_id = ? AND s.is_active = 1 AND s.is_deleted = 0
  AND p.public_id = ? AND p.is_deleted = 0
FOR UPDATE`, actorUserID, spacePublicID, planPublicID).Scan(&userID, &spaceID, &planID)
	return userID, spaceID, planID, err
}

func normalizeNullableClock(value sql.NullString) (string, error) {
	if !value.Valid || strings.TrimSpace(value.String) == "" {
		return "", nil
	}
	return normalizeClock(value.String)
}

func mapPlanDuplicate(err error) error {
	var mysqlErr *mysqldriver.MySQLError
	if errors.As(err, &mysqlErr) && mysqlErr.Number == 1062 {
		return ErrPlanConflict
	}
	return err
}

func validateRepoContext(ctx context.Context) error {
	if ctx == nil {
		return errors.New("nil context")
	}
	return ctx.Err()
}
