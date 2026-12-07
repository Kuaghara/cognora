package plan

import (
	"context"
	"database/sql"
	"errors"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
)

func TestMySQLRepositoryResolveActiveSpaceID(t *testing.T) {
	repository, mock := newPlanMySQLMock(t)
	mock.ExpectQuery("SELECT s\\.public_id[\\s\\S]+FROM users AS u[\\s\\S]+s\\.is_active = 1").
		WithArgs("usr_actor").
		WillReturnRows(sqlmock.NewRows([]string{"public_id"}).AddRow("spc_primary"))

	spaceID, err := repository.ResolveActiveSpaceID(context.Background(), "usr_actor")
	if err != nil {
		t.Fatalf("ResolveActiveSpaceID() error = %v", err)
	}
	if spaceID != "spc_primary" {
		t.Fatalf("spaceID = %q", spaceID)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryResolveActiveSpaceIDReturnsNoActiveSpace(t *testing.T) {
	repository, mock := newPlanMySQLMock(t)
	mock.ExpectQuery("SELECT s\\.public_id[\\s\\S]+FROM users AS u").
		WithArgs("usr_actor").
		WillReturnError(sql.ErrNoRows)

	if _, err := repository.ResolveActiveSpaceID(context.Background(), "usr_actor"); !errors.Is(err, ErrNoActiveSpace) {
		t.Fatalf("error = %v, want ErrNoActiveSpace", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryCreatePlanWithTasksIsAtomic(t *testing.T) {
	repository, mock := newPlanMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	item := Plan{
		PublicID:    "00000000000000000000000001",
		UserID:      "usr_actor",
		SpaceID:     "spc_primary",
		Title:       "考研计划",
		Description: "描述",
		PlanType:    "考研",
		StartDate:   date(2026, 11, 20),
		EndDate:     date(2026, 11, 26),
		Status:      StatusInProgress,
		Source:      SourceManual,
		CreatedAt:   now,
		UpdatedAt:   now,
		Tasks: []Task{{
			PublicID:    "00000000000000000000000002",
			Title:       "阅读",
			Date:        date(2026, 11, 21),
			StartTime:   "08:00",
			EndTime:     "09:00",
			Type:        "READING",
			Note:        "两篇",
			IsCompleted: false,
		}},
	}

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u\\.id, s\\.id[\\s\\S]+FROM users AS u[\\s\\S]+FOR UPDATE").
		WithArgs("usr_actor", "spc_primary").
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(7, 4))
	mock.ExpectExec("INSERT INTO study_plans").
		WithArgs(
			item.PublicID, int64(7), int64(4), item.Title, item.Description,
			item.PlanType, item.StartDate, item.EndDate, string(item.Status),
			string(item.Source), item.IsLongTerm, item.CreatedAt, item.UpdatedAt,
		).
		WillReturnResult(sqlmock.NewResult(11, 1))
	mock.ExpectExec("INSERT INTO plan_tasks").
		WithArgs(
			item.Tasks[0].PublicID, int64(7), int64(4), int64(11),
			item.Tasks[0].Title, item.Tasks[0].Date, item.Tasks[0].StartTime,
			item.Tasks[0].EndTime, item.Tasks[0].Type, item.Tasks[0].Note,
			false,
		).
		WillReturnResult(sqlmock.NewResult(12, 1))
	mock.ExpectCommit()

	stored, err := repository.CreatePlan(context.Background(), "usr_actor", "spc_primary", item)
	if err != nil {
		t.Fatalf("CreatePlan() error = %v", err)
	}
	if stored.PublicID != item.PublicID || len(stored.Tasks) != 1 {
		t.Fatalf("stored plan = %#v", stored)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryListWeekPlansScopesAndMapsTasks(t *testing.T) {
	repository, mock := newPlanMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	weekStart := date(2026, 11, 17)
	weekEnd := date(2026, 11, 23)
	columns := []string{
		"public_id", "user_public_id", "space_public_id", "title", "description",
		"plan_type", "start_date", "end_date", "status", "source", "is_long_term",
		"created_at", "updated_at", "is_deleted", "task_public_id", "task_title",
		"task_date", "start_time", "end_time", "task_type", "note", "is_completed",
	}
	rows := sqlmock.NewRows(columns).
		AddRow(
			"00000000000000000000000001", "usr_actor", "spc_primary", "计划", "描述",
			"考研", weekStart, weekEnd, "IN_PROGRESS", "MANUAL", true,
			now, now, false,
			"00000000000000000000000002", "英语", weekStart, "08:00:00", "09:00:00",
			"READING", "两篇", true,
		).
		AddRow(
			"00000000000000000000000001", "usr_actor", "spc_primary", "计划", "描述",
			"考研", weekStart, weekEnd, "IN_PROGRESS", "MANUAL", true,
			now, now, false,
			"00000000000000000000000003", "数学", weekEnd, nil, nil,
			"REVIEW", "", false,
		)
	mock.ExpectQuery("SELECT[\\s\\S]+FROM study_plans AS p[\\s\\S]+WHERE u\\.public_id = \\?").
		WithArgs("usr_actor", "spc_primary", weekEnd, weekStart).
		WillReturnRows(rows)

	items, err := repository.ListWeekPlans(context.Background(), "usr_actor", "spc_primary", weekStart, weekEnd)
	if err != nil {
		t.Fatalf("ListWeekPlans() error = %v", err)
	}
	if len(items) != 1 || len(items[0].Tasks) != 2 || !items[0].IsLongTerm {
		t.Fatalf("items = %#v", items)
	}
	if items[0].Tasks[0].StartTime != "08:00" || items[0].Tasks[1].Type != "REVIEW" {
		t.Fatalf("tasks = %#v", items[0].Tasks)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryGetPlanReturnsNotFoundForCrossSpace(t *testing.T) {
	repository, mock := newPlanMySQLMock(t)
	columns := []string{
		"public_id", "user_public_id", "space_public_id", "title", "description",
		"plan_type", "start_date", "end_date", "status", "source", "is_long_term",
		"created_at", "updated_at", "is_deleted", "task_public_id", "task_title",
		"task_date", "start_time", "end_time", "task_type", "note", "is_completed",
	}
	mock.ExpectQuery("SELECT[\\s\\S]+FROM study_plans AS p[\\s\\S]+p\\.public_id = \\?").
		WithArgs("usr_actor", "spc_other", "00000000000000000000000001").
		WillReturnRows(sqlmock.NewRows(columns))

	_, err := repository.GetPlan(
		context.Background(),
		"usr_actor",
		"spc_other",
		"00000000000000000000000001",
	)
	if !errors.Is(err, ErrPlanNotFound) {
		t.Fatalf("error = %v, want ErrPlanNotFound", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryUpdatePlanReplacesTasksInTransaction(t *testing.T) {
	repository, mock := newPlanMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	item := Plan{
		PublicID:    "00000000000000000000000001",
		UserID:      "usr_actor",
		SpaceID:     "spc_primary",
		Title:       "更新后的计划",
		Description: "描述",
		PlanType:    "考研",
		StartDate:   date(2026, 11, 20),
		EndDate:     date(2026, 11, 26),
		Status:      StatusCompleted,
		Source:      SourceManual,
		UpdatedAt:   now,
		Tasks: []Task{{
			PublicID: "00000000000000000000000002",
			Title:    "任务",
			Date:     date(2026, 11, 21),
			Type:     "STUDY",
		}},
	}

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u\\.id, s\\.id, p\\.id[\\s\\S]+FROM users AS u[\\s\\S]+FOR UPDATE").
		WithArgs("usr_actor", "spc_primary", item.PublicID).
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id", "plan_id"}).AddRow(7, 4, 11))
	mock.ExpectExec("UPDATE study_plans[\\s\\S]+SET title = \\?").
		WithArgs(
			item.Title, item.Description, item.PlanType, item.StartDate,
			item.EndDate, string(item.Status), item.IsLongTerm, item.UpdatedAt,
			int64(7), int64(4), int64(11),
		).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("DELETE FROM plan_tasks[\\s\\S]+WHERE user_id = \\?").
		WithArgs(int64(7), int64(4), int64(11)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("INSERT INTO plan_tasks").
		WithArgs(
			item.Tasks[0].PublicID, int64(7), int64(4), int64(11),
			item.Tasks[0].Title, item.Tasks[0].Date, "", "", "STUDY", "", false,
		).
		WillReturnResult(sqlmock.NewResult(12, 1))
	mock.ExpectCommit()

	stored, err := repository.UpdatePlan(context.Background(), "usr_actor", "spc_primary", item, true)
	if err != nil {
		t.Fatalf("UpdatePlan() error = %v", err)
	}
	if stored.Title != item.Title || len(stored.Tasks) != 1 {
		t.Fatalf("stored plan = %#v", stored)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositorySoftDeletePlanScopesOwnership(t *testing.T) {
	repository, mock := newPlanMySQLMock(t)
	deletedAt := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u\\.id, s\\.id, p\\.id[\\s\\S]+p\\.public_id = \\?[\\s\\S]+FOR UPDATE").
		WithArgs("usr_actor", "spc_primary", "00000000000000000000000001").
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id", "plan_id"}).AddRow(7, 4, 11))
	mock.ExpectExec("UPDATE study_plans[\\s\\S]+SET is_deleted = 1").
		WithArgs(deletedAt, deletedAt, int64(7), int64(4), int64(11)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	if err := repository.SoftDeletePlan(
		context.Background(),
		"usr_actor",
		"spc_primary",
		"00000000000000000000000001",
		deletedAt,
	); err != nil {
		t.Fatalf("SoftDeletePlan() error = %v", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositorySoftDeletePlanMapsMissingToNotFound(t *testing.T) {
	repository, mock := newPlanMySQLMock(t)
	deletedAt := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u\\.id, s\\.id, p\\.id[\\s\\S]+FOR UPDATE").
		WithArgs("usr_other", "spc_primary", "00000000000000000000000001").
		WillReturnError(sql.ErrNoRows)
	mock.ExpectRollback()

	err := repository.SoftDeletePlan(
		context.Background(),
		"usr_other",
		"spc_primary",
		"00000000000000000000000001",
		deletedAt,
	)
	if !errors.Is(err, ErrPlanNotFound) {
		t.Fatalf("error = %v, want ErrPlanNotFound", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func newPlanMySQLMock(t *testing.T) (*MySQLRepository, sqlmock.Sqlmock) {
	t.Helper()
	db, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New() error = %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	repository, err := NewMySQLRepository(db)
	if err != nil {
		t.Fatalf("NewMySQLRepository() error = %v", err)
	}
	return repository, mock
}

func date(year int, month time.Month, day int) time.Time {
	return time.Date(year, month, day, 0, 0, 0, 0, time.UTC)
}
