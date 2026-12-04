package report

import (
	"context"
	"database/sql"
	"errors"
	"fmt"

	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/database"
)

const (
	maxDailyRows = 14
	maxTagRows   = 500
)

var _ Repository = (*MySQLRepo)(nil)

// MySQLRepo 在单库 cognora 上跨 5 张业务表执行只读实时 SQL 聚合（不依赖 study_reports 表）。
type MySQLRepo struct {
	db *database.DB
}

// NewMySQLRepo 构造周报只读聚合 MySQL 仓储。
func NewMySQLRepo(db *database.DB) (*MySQLRepo, error) {
	if db == nil {
		return nil, errors.New("report database is required")
	}
	return &MySQLRepo{db: db}, nil
}

type spaceOwner struct {
	UserID  uint64 `db:"user_id"`
	SpaceID uint64 `db:"space_id"`
}

type planAggRow struct {
	Total     int `db:"total_plans"`
	Completed int `db:"completed_plans"`
}

type taskDayRow struct {
	Day       string `db:"day_str"`
	Total     int    `db:"total_tasks"`
	Completed int    `db:"completed_tasks"`
}

type problemDayRow struct {
	Day     string `db:"day_str"`
	Total   int    `db:"total_problems"`
	Correct int    `db:"correct_problems"`
}

type reciteDayRow struct {
	Day         string  `db:"day_str"`
	Total       int     `db:"total_recites"`
	AccuracySum float64 `db:"accuracy_sum"`
}

type wrongDayRow struct {
	Day   string `db:"day_str"`
	Total int    `db:"total_wrongs"`
}

// AggregateWeekly 实时聚合指定用户与学习空间在 CST 7 天窗口内的计划、任务、做题、背诵与错题统计。
func (r *MySQLRepo) AggregateWeekly(
	ctx context.Context,
	userID, spaceID string,
	win Window,
	tagFilter string,
) (WeeklyReport, error) {
	conn := r.db.Conn(ctx)
	owner, err := resolveOwner(ctx, conn, userID, spaceID)
	if err != nil {
		return WeeklyReport{}, err
	}

	out := initReport(userID, spaceID, win)
	dailyMap := initDailyMap(win)

	if err := r.fillPlans(ctx, conn, owner, win, &out); err != nil {
		return WeeklyReport{}, err
	}
	if err := r.fillTasks(ctx, conn, owner, win, dailyMap, &out); err != nil {
		return WeeklyReport{}, err
	}
	if err := r.fillProblems(ctx, conn, owner, win, dailyMap, &out); err != nil {
		return WeeklyReport{}, err
	}
	if err := r.fillRecites(ctx, conn, owner, win, dailyMap, &out); err != nil {
		return WeeklyReport{}, err
	}
	if err := r.fillWrongs(ctx, conn, owner, win, dailyMap, &out); err != nil {
		return WeeklyReport{}, err
	}
	tags, err := r.aggregateTags(ctx, conn, owner, win, tagFilter)
	if err != nil {
		return WeeklyReport{}, err
	}
	out.KnowledgeTags = tags
	out.Daily = orderedDaily(win, dailyMap)
	return out, nil
}

func resolveOwner(
	ctx context.Context,
	conn sqlx.ExtContext,
	userID, spaceID string,
) (spaceOwner, error) {
	const query = `
SELECT u.id AS user_id, s.id AS space_id
  FROM learning_spaces s
  JOIN users u ON u.id = s.user_id
 WHERE u.public_id = ? AND u.is_deleted = 0
   AND s.public_id = ? AND s.is_deleted = 0
 LIMIT 1`

	var owner spaceOwner
	err := sqlx.GetContext(ctx, conn, &owner, query, userID, spaceID)
	if errors.Is(err, sql.ErrNoRows) {
		return spaceOwner{}, ErrNotFound
	}
	if err != nil {
		return spaceOwner{}, fmt.Errorf("resolve report owner: %w", err)
	}
	return owner, nil
}

func (r *MySQLRepo) fillPlans(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner spaceOwner,
	win Window,
	out *WeeklyReport,
) error {
	const query = `
SELECT COUNT(id) AS total_plans,
       COALESCE(SUM(CASE WHEN status = 'COMPLETED' THEN 1 ELSE 0 END), 0) AS completed_plans
  FROM study_plans
 WHERE user_id = ? AND space_id = ? AND is_deleted = 0
   AND start_date <= ? AND end_date >= ?`

	var row planAggRow
	err := sqlx.GetContext(ctx, conn, &row, query, owner.UserID, owner.SpaceID, win.EndDate, win.StartDate)
	if err != nil {
		return fmt.Errorf("aggregate weekly plans: %w", err)
	}
	out.PlanCount = row.Total
	out.CompletedPlanCount = row.Completed
	return nil
}

func (r *MySQLRepo) fillTasks(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner spaceOwner,
	win Window,
	daily map[string]*DailyStat,
	out *WeeklyReport,
) error {
	const query = `
SELECT DATE_FORMAT(task_date, '%Y-%m-%d') AS day_str,
       COUNT(id) AS total_tasks,
       COALESCE(SUM(CASE WHEN status = 'COMPLETED' OR is_completed = 1 THEN 1 ELSE 0 END), 0) AS completed_tasks
  FROM plan_tasks
 WHERE user_id = ? AND space_id = ? AND is_deleted = 0
   AND task_date >= ? AND task_date <= ?
 GROUP BY day_str
 ORDER BY day_str ASC
 LIMIT ?`

	var rows []taskDayRow
	err := sqlx.SelectContext(
		ctx, conn, &rows, query,
		owner.UserID, owner.SpaceID, win.StartDate, win.EndDate, maxDailyRows,
	)
	if err != nil {
		return fmt.Errorf("aggregate weekly plan tasks: %w", err)
	}
	for _, row := range rows {
		if slot, ok := daily[row.Day]; ok {
			slot.TaskCount = row.Total
			slot.CompletedTaskCount = row.Completed
		}
		out.TaskCount += row.Total
		out.CompletedTaskCount += row.Completed
	}
	return nil
}

func (r *MySQLRepo) fillProblems(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner spaceOwner,
	win Window,
	daily map[string]*DailyStat,
	out *WeeklyReport,
) error {
	// 以 UTC+8 偏移对齐 Asia/Shanghai 自然日，不依赖 MySQL 时区表是否初始化。
	const query = `
SELECT DATE_FORMAT(DATE_ADD(created_at, INTERVAL 8 HOUR), '%Y-%m-%d') AS day_str,
       COUNT(id) AS total_problems,
       COALESCE(SUM(CASE WHEN is_correct = 1 THEN 1 ELSE 0 END), 0) AS correct_problems
  FROM problem_records
 WHERE user_id = ? AND space_id = ?
   AND created_at >= ? AND created_at < ?
 GROUP BY day_str
 ORDER BY day_str ASC
 LIMIT ?`

	var rows []problemDayRow
	err := sqlx.SelectContext(
		ctx, conn, &rows, query,
		owner.UserID, owner.SpaceID, win.StartUTC, win.EndUTC, maxDailyRows,
	)
	if err != nil {
		return fmt.Errorf("aggregate weekly problems: %w", err)
	}
	for _, row := range rows {
		if slot, ok := daily[row.Day]; ok {
			slot.ProblemCount = row.Total
			slot.CorrectCount = row.Correct
		}
		out.ProblemCount += row.Total
		out.CorrectCount += row.Correct
	}
	return nil
}

func (r *MySQLRepo) fillRecites(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner spaceOwner,
	win Window,
	daily map[string]*DailyStat,
	out *WeeklyReport,
) error {
	const query = `
SELECT DATE_FORMAT(DATE_ADD(created_at, INTERVAL 8 HOUR), '%Y-%m-%d') AS day_str,
       COUNT(id) AS total_recites,
       COALESCE(SUM(accuracy), 0) AS accuracy_sum
  FROM recite_records
 WHERE user_id = ? AND space_id = ?
   AND created_at >= ? AND created_at < ?
 GROUP BY day_str
 ORDER BY day_str ASC
 LIMIT ?`

	var rows []reciteDayRow
	err := sqlx.SelectContext(
		ctx, conn, &rows, query,
		owner.UserID, owner.SpaceID, win.StartUTC, win.EndUTC, maxDailyRows,
	)
	if err != nil {
		return fmt.Errorf("aggregate weekly recites: %w", err)
	}
	var sumAcc float64
	for _, row := range rows {
		if slot, ok := daily[row.Day]; ok {
			slot.ReciteCount = row.Total
			if row.Total > 0 {
				slot.AverageAccuracy = round2(row.AccuracySum / float64(row.Total))
			}
		}
		out.ReciteCount += row.Total
		sumAcc += row.AccuracySum
	}
	if out.ReciteCount > 0 {
		out.AverageAccuracy = round2(sumAcc / float64(out.ReciteCount))
	}
	return nil
}

func (r *MySQLRepo) fillWrongs(
	ctx context.Context,
	conn sqlx.ExtContext,
	owner spaceOwner,
	win Window,
	daily map[string]*DailyStat,
	out *WeeklyReport,
) error {
	const query = `
SELECT DATE_FORMAT(DATE_ADD(created_at, INTERVAL 8 HOUR), '%Y-%m-%d') AS day_str,
       COUNT(id) AS total_wrongs
  FROM wrong_book
 WHERE user_id = ? AND space_id = ? AND is_deleted = 0
   AND created_at >= ? AND created_at < ?
 GROUP BY day_str
 ORDER BY day_str ASC
 LIMIT ?`

	var rows []wrongDayRow
	err := sqlx.SelectContext(
		ctx, conn, &rows, query,
		owner.UserID, owner.SpaceID, win.StartUTC, win.EndUTC, maxDailyRows,
	)
	if err != nil {
		return fmt.Errorf("aggregate weekly wrong book: %w", err)
	}
	for _, row := range rows {
		if slot, ok := daily[row.Day]; ok {
			slot.WrongCount = row.Total
		}
		out.WrongCount += row.Total
	}
	return nil
}
