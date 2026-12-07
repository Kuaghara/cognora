package report

import (
	"context"
	"database/sql"
	"errors"
	"regexp"
	"testing"
	"time"

	sqlmock "github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/database"
)

func TestMySQLRepoAggregateWeeklyAcrossFiveTables(t *testing.T) {
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New failed: %v", err)
	}
	defer func() { _ = rawDB.Close() }()

	repo, err := NewMySQLRepo(database.New(sqlx.NewDb(rawDB, "mysql")))
	if err != nil {
		t.Fatalf("NewMySQLRepo failed: %v", err)
	}

	cst := loadCST()
	anchor := time.Date(2026, 11, 29, 0, 0, 0, 0, cst)
	win := buildWindow(anchor, &anchor, cst)

	// 1. 校验用户与空间归属
	mock.ExpectQuery(regexp.QuoteMeta("FROM learning_spaces s")).
		WithArgs("u1", "s1").
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(uint64(10), uint64(20)))

	// 2. study_plans
	mock.ExpectQuery(regexp.QuoteMeta("FROM study_plans")).
		WithArgs(uint64(10), uint64(20), "2026-12-05", "2026-11-29").
		WillReturnRows(sqlmock.NewRows([]string{"total_plans", "completed_plans"}).AddRow(3, 1))

	// 3. plan_tasks
	mock.ExpectQuery(regexp.QuoteMeta("FROM plan_tasks")).
		WithArgs(uint64(10), uint64(20), "2026-11-29", "2026-12-05", maxDailyRows).
		WillReturnRows(sqlmock.NewRows([]string{"day_str", "total_tasks", "completed_tasks"}).
			AddRow("2026-12-01", 4, 3).
			AddRow("2026-12-04", 2, 2))

	// 4. problem_records (daily)
	mock.ExpectQuery(regexp.QuoteMeta("FROM problem_records")).
		WithArgs(uint64(10), uint64(20), win.StartUTC, win.EndUTC, maxDailyRows).
		WillReturnRows(sqlmock.NewRows([]string{"day_str", "total_problems", "correct_problems"}).
			AddRow("2026-12-01", 5, 4).
			AddRow("2026-12-05", 3, 2))

	// 5. recite_records (daily)
	mock.ExpectQuery(regexp.QuoteMeta("FROM recite_records")).
		WithArgs(uint64(10), uint64(20), win.StartUTC, win.EndUTC, maxDailyRows).
		WillReturnRows(sqlmock.NewRows([]string{"day_str", "total_recites", "accuracy_sum"}).
			AddRow("2026-12-01", 2, 185.0))

	// 6. wrong_book (daily)
	mock.ExpectQuery(regexp.QuoteMeta("FROM wrong_book")).
		WithArgs(uint64(10), uint64(20), win.StartUTC, win.EndUTC, maxDailyRows).
		WillReturnRows(sqlmock.NewRows([]string{"day_str", "total_wrongs"}).
			AddRow("2026-12-05", 2))

	// 7. problem_records (tags)
	mock.ExpectQuery(regexp.QuoteMeta("SELECT is_correct, knowledge_tags_json")).
		WithArgs(uint64(10), uint64(20), win.StartUTC, win.EndUTC, maxTagRows).
		WillReturnRows(sqlmock.NewRows([]string{"is_correct", "knowledge_tags_json"}).
			AddRow(false, []byte(`["极限","微积分"]`)).
			AddRow(true, []byte(`["极限"]`)))

	// 8. wrong_book (tags)
	mock.ExpectQuery(regexp.QuoteMeta("SELECT knowledge_tag, COUNT(id) AS wrong_total")).
		WithArgs(uint64(10), uint64(20), win.StartUTC, win.EndUTC, maxTagRows).
		WillReturnRows(sqlmock.NewRows([]string{"knowledge_tag", "wrong_total"}).
			AddRow("极限", 2))

	rep, err := repo.AggregateWeekly(context.Background(), "u1", "s1", win, "")
	if err != nil {
		t.Fatalf("AggregateWeekly failed: %v", err)
	}
	if rep.PlanCount != 3 || rep.CompletedPlanCount != 1 {
		t.Fatalf("plan counts = %d/%d", rep.CompletedPlanCount, rep.PlanCount)
	}
	if rep.TaskCount != 6 || rep.CompletedTaskCount != 5 {
		t.Fatalf("task counts = %d/%d", rep.CompletedTaskCount, rep.TaskCount)
	}
	if rep.ProblemCount != 8 || rep.CorrectCount != 6 {
		t.Fatalf("problem counts = %d/%d", rep.CorrectCount, rep.ProblemCount)
	}
	if rep.ReciteCount != 2 || rep.AverageAccuracy != 92.5 {
		t.Fatalf("recite stats = %d / %.2f", rep.ReciteCount, rep.AverageAccuracy)
	}
	if rep.WrongCount != 2 {
		t.Fatalf("wrong count = %d, want 2", rep.WrongCount)
	}
	if len(rep.Daily) != 7 || rep.Daily[2].Date != "2026-12-01" || rep.Daily[2].TaskCount != 4 {
		t.Fatalf("daily[2] = %+v", rep.Daily[2])
	}
	if len(rep.KnowledgeTags) != 2 || rep.KnowledgeTags[0].KnowledgeTag != "极限" || rep.KnowledgeTags[0].WrongCount != 2 {
		t.Fatalf("knowledge tags = %+v", rep.KnowledgeTags)
	}

	// 不归属该用户的空间返回 ErrNotFound。
	mock.ExpectQuery(regexp.QuoteMeta("FROM learning_spaces s")).
		WithArgs("u2", "s1").
		WillReturnError(sql.ErrNoRows)
	if _, err := repo.AggregateWeekly(context.Background(), "u2", "s1", win, ""); !errors.Is(err, ErrNotFound) {
		t.Fatalf("foreign space err = %v, want ErrNotFound", err)
	}

	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet SQL expectations: %v", err)
	}
}
