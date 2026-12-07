package plan_test

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
	"github.com/Kuaghara/cognora/business-api/internal/plan/planfake"
	"github.com/Kuaghara/cognora/business-api/internal/space"
)

type stubSpaceMap struct {
	byActor map[string]space.ResolvedSpace
}

func (s stubSpaceMap) ResolveSpace(_ context.Context, actor, _ string) (space.ResolvedSpace, error) {
	res, ok := s.byActor[actor]
	if !ok {
		return space.ResolvedSpace{}, apperr.ErrNoActiveSpace
	}
	return res, nil
}

func TestCSTWeekAndPlanLifecycle(t *testing.T) {
	// 2026-12-04 17:00 UTC == 2026-12-05 01:00 CST (next calendar day in Asia/Shanghai!).
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 17, 0, 0, 0, time.UTC)}
	spaces := stubSpaceMap{byActor: map[string]space.ResolvedSpace{
		"u1": {UserID: 1, SpaceID: 10, UserPublicID: "u1", SpacePublicID: "s10", IsActive: true},
		"u2": {UserID: 2, SpaceID: 20, UserPublicID: "u2", SpacePublicID: "s20", IsActive: true},
	}}
	svc := plan.NewService(plan.Deps{Repo: planfake.New(), Spaces: spaces, Clock: clk})
	ctx := context.Background()

	// No active space -> 4091.
	if _, err := svc.Week(ctx, "no-space", nil); !errors.Is(err, apperr.ErrNoActiveSpace) {
		t.Fatalf("Week(no-space) error = %v, want 4091", err)
	}

	// AI plan exceeding 30 days rejected; manual long-term > 30 days allowed.
	start := time.Date(2026, 12, 5, 0, 0, 0, 0, time.UTC)
	if _, err := svc.CreatePlanWithTasks(ctx, "u1", plan.CreateInput{
		Title:      "AI超长计划",
		StartDate:  start,
		EndDate:    start.AddDate(0, 0, 40),
		Source:     plan.SourceAI,
		IsLongTerm: true,
	}); !errors.Is(err, apperr.Invalid("")) {
		t.Fatalf("AI >30d error = %v, want 4000", err)
	}

	created, err := svc.CreatePlanWithTasks(ctx, "u1", plan.CreateInput{
		Title:      "高数冲刺",
		PlanType:   "REVIEW",
		StartDate:  start,
		EndDate:    start.AddDate(0, 0, 60),
		Source:     plan.SourceManual,
		IsLongTerm: true,
		Tasks: []plan.TaskInput{
			{Title: "极限专题", Date: start, StartTime: "09:00", EndTime: "10:30"},
		},
	})
	if err != nil || len(created.Tasks) != 1 || created.Tasks[0].DurationMinutes == nil ||
		*created.Tasks[0].DurationMinutes != 90 {
		t.Fatalf("CreatePlanWithTasks() = (%+v, %v)", created, err)
	}

	// Default weekStart uses CST date 2026-12-05.
	view, err := svc.Week(ctx, "u1", nil)
	if err != nil || view.WeekStart.Format("2006-01-02") != "2026-12-05" || len(view.Tasks) != 1 {
		t.Fatalf("Week() = (%+v, %v)", view, err)
	}

	// Cross-user access returns 4040.
	if _, err := svc.Get(ctx, "u2", created.PublicID); !errors.Is(err, plan.ErrNotFound) {
		t.Fatalf("cross-user Get error = %v, want 4040", err)
	}

	// UpdateTaskStatus syncs is_completed + status in both directions.
	tk, err := svc.UpdateTaskStatus(ctx, "u1", "", created.Tasks[0].PublicID, true, "")
	if err != nil || !tk.IsCompleted || tk.Status != plan.StatusCompleted {
		t.Fatalf("UpdateTaskStatus(completed) = (%+v, %v)", tk, err)
	}
	tk, err = svc.UpdateTaskStatus(ctx, "u1", created.PublicID, created.Tasks[0].PublicID, true, plan.StatusPending)
	if err != nil || tk.IsCompleted || tk.Status != plan.StatusPending {
		t.Fatalf("UpdateTaskStatus(pending) = (%+v, %v)", tk, err)
	}

	// QueryPlans + PreviewDelete + DeletePlan.
	queried, err := svc.QueryPlans(ctx, "u1", plan.QueryFilter{
		Range:    plan.RangeThisWeek,
		Statuses: []plan.Status{plan.StatusPending},
	})
	if err != nil || len(queried) != 1 {
		t.Fatalf("QueryPlans() = (%d, %v), want 1", len(queried), err)
	}
	prev, err := svc.PreviewDelete(ctx, "u1", created.PublicID)
	if err != nil || prev.TaskCount != 1 {
		t.Fatalf("PreviewDelete() = (%+v, %v)", prev, err)
	}
	if err := svc.DeletePlan(ctx, "u1", created.PublicID); err != nil {
		t.Fatal(err)
	}
	if _, err := svc.Get(ctx, "u1", created.PublicID); !errors.Is(err, plan.ErrNotFound) {
		t.Fatalf("Get after delete error = %v, want 4040", err)
	}
}

func TestMySQLRepoBatchNamedExecInsideSingleTx(t *testing.T) {
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = rawDB.Close() }()

	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	spaces := stubSpaceMap{byActor: map[string]space.ResolvedSpace{
		"u1": {UserID: 1, SpaceID: 10, UserPublicID: "u1", SpacePublicID: "s10", IsActive: true},
	}}
	svc := plan.NewService(plan.Deps{DB: db, Repo: plan.NewMySQLRepo(db), Spaces: spaces})

	mock.ExpectBegin()
	mock.ExpectExec("INSERT INTO study_plans").WillReturnResult(sqlmock.NewResult(42, 1))
	mock.ExpectExec("INSERT INTO plan_tasks").WillReturnResult(sqlmock.NewResult(100, 2))
	mock.ExpectCommit()

	day := time.Date(2026, 12, 5, 0, 0, 0, 0, time.UTC)
	created, err := svc.CreatePlanWithTasks(context.Background(), "u1", plan.CreateInput{
		Title:     "真题刷题",
		StartDate: day,
		EndDate:   day.AddDate(0, 0, 6),
		Tasks: []plan.TaskInput{
			{Title: "套卷一", Date: day},
			{Title: "套卷二", Date: day.AddDate(0, 0, 1)},
		},
	})
	if err != nil || created.ID != 42 || len(created.Tasks) != 2 {
		t.Fatalf("CreatePlanWithTasks(sqlmock) = (%+v, %v)", created, err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet expectations: %v", err)
	}
}

func TestUpdatePlanReplacesTasksWithFreshPublicIDAndLengthCaps(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 17, 0, 0, 0, time.UTC)}
	spaces := stubSpaceMap{byActor: map[string]space.ResolvedSpace{
		"u1": {UserID: 1, SpaceID: 10, UserPublicID: "u1", SpacePublicID: "s10", IsActive: true},
	}}
	repo := planfake.New()
	svc := plan.NewService(plan.Deps{Repo: repo, Spaces: spaces, Clock: clk})
	ctx := context.Background()
	day := time.Date(2026, 12, 5, 0, 0, 0, 0, time.UTC)

	created, err := svc.CreatePlanWithTasks(ctx, "u1", plan.CreateInput{
		Title:     "线代专项",
		StartDate: day,
		EndDate:   day.AddDate(0, 0, 5),
		Tasks:     []plan.TaskInput{{Title: "行列式", Date: day}},
	})
	if err != nil || len(created.Tasks) != 1 {
		t.Fatalf("CreatePlanWithTasks() = (%+v, %v)", created, err)
	}
	origTaskID := created.Tasks[0].PublicID

	// Status-only patch must sync PlanStatus on returned tasks.
	inProg := plan.StatusInProgress
	patched, err := svc.UpdatePlan(ctx, "u1", created.PublicID, plan.UpdateInput{Status: &inProg})
	if err != nil || len(patched.Tasks) != 1 || patched.Tasks[0].PlanStatus != plan.StatusInProgress {
		t.Fatalf("UpdatePlan(status) = (%+v, %v)", patched, err)
	}

	// Replacing tasks when caller echoes existing PublicID must mint fresh ID and avoid uk_task_public_id collision.
	repl := []plan.TaskInput{{PublicID: origTaskID, Title: "矩阵分解", Date: day}}
	replaced, err := svc.UpdatePlan(ctx, "u1", created.PublicID, plan.UpdateInput{Tasks: &repl})
	if err != nil || len(replaced.Tasks) != 1 || replaced.Tasks[0].PublicID == origTaskID {
		t.Fatalf("UpdatePlan(replace) = (%+v, %v)", replaced, err)
	}
	// Fake enforces global uk_task_public_id including soft-deleted rows.
	if err := repo.InsertTasksBatch(ctx, []plan.Task{{PublicID: origTaskID}}); !errors.Is(err, apperr.ErrDuplicate) {
		t.Fatalf("duplicate soft-deleted PublicID error = %v, want ErrDuplicate", err)
	}

	// VARCHAR strict-mode length caps return 4000.
	badInputs := []plan.CreateInput{
		{Title: strings.Repeat("计", 201), StartDate: day, EndDate: day},
		{Title: "ok", Description: strings.Repeat("描", 2001), StartDate: day, EndDate: day},
		{Title: "ok", PlanType: strings.Repeat("T", 33), StartDate: day, EndDate: day},
		{
			Title: "ok", StartDate: day, EndDate: day,
			Tasks: []plan.TaskInput{{Title: strings.Repeat("任", 201), Date: day}},
		},
		{
			Title: "ok", StartDate: day, EndDate: day,
			Tasks: []plan.TaskInput{{Title: "t", Type: strings.Repeat("X", 33), Date: day}},
		},
		{
			Title: "ok", StartDate: day, EndDate: day,
			Tasks: []plan.TaskInput{{Title: "t", Note: strings.Repeat("备", 1001), Date: day}},
		},
	}
	for i, bad := range badInputs {
		if _, err := svc.CreatePlanWithTasks(ctx, "u1", bad); !errors.Is(err, apperr.Invalid("")) {
			t.Fatalf("case %d: error = %v, want 4000", i, err)
		}
	}
}
