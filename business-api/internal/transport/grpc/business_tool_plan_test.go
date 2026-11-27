package grpctransport

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/plan"
	"github.com/Kuaghara/complection/business-api/internal/plan/planfake"
)

func newTestPlanToolServer(t *testing.T, now time.Time) *businessToolServer {
	t.Helper()
	repo := planfake.NewRepository()
	repo.SetActiveSpace("usr_1", "spc_1")
	svc, err := plan.NewService(repo, plan.WithClock(func() time.Time { return now }))
	if err != nil {
		t.Fatalf("plan.NewService() error = %v", err)
	}
	return &businessToolServer{
		tools: ToolDependencies{Plans: svc},
	}
}

func TestExecutePlanCreateTodayPlanDerivesInProgressStatusAndSequentialTimes(t *testing.T) {
	now := time.Date(2026, 11, 26, 8, 0, 0, 0, time.UTC)
	srv := newTestPlanToolServer(t, now)

	raw := `{
		"draft": {
			"title": "今天 1 小时数学冲刺",
			"startDate": "2026-11-26",
			"endDate": "2026-11-26",
			"tasks": [
				{"date": "2026-11-26", "title": "错题回顾", "durationMinutes": 20},
				{"date": "2026-11-26", "title": "专题练习", "durationMinutes": 40}
			],
			"knowledgeTags": ["实数分类"]
		}
	}`
	result, err := srv.executePlanCreate(context.Background(), "usr_1", raw)
	if err != nil {
		t.Fatalf("executePlanCreate() error = %v", err)
	}
	created, ok := result.(plan.Plan)
	if !ok {
		t.Fatalf("unexpected result type %T", result)
	}
	if created.Status != plan.StatusInProgress {
		t.Fatalf("created.Status = %s, want %s", created.Status, plan.StatusInProgress)
	}
	if created.Source != plan.SourceAI {
		t.Fatalf("created.Source = %s, want %s", created.Source, plan.SourceAI)
	}
	if created.IsLongTerm {
		t.Fatalf("created.IsLongTerm = true, want false")
	}
	if len(created.Tasks) != 2 {
		t.Fatalf("len(created.Tasks) = %d, want 2", len(created.Tasks))
	}
	if created.Tasks[0].StartTime != "09:00" || created.Tasks[0].EndTime != "09:20" {
		t.Fatalf("task[0] time = %s-%s, want 09:00-09:20", created.Tasks[0].StartTime, created.Tasks[0].EndTime)
	}
	if created.Tasks[1].StartTime != "09:20" || created.Tasks[1].EndTime != "10:00" {
		t.Fatalf("task[1] time = %s-%s, want 09:20-10:00", created.Tasks[1].StartTime, created.Tasks[1].EndTime)
	}
}

func TestExecutePlanCreateFutureMultiDayAndTimeOverflow(t *testing.T) {
	now := time.Date(2026, 11, 26, 8, 0, 0, 0, time.UTC)
	srv := newTestPlanToolServer(t, now)

	raw := `{
		"draft": {
			"title": "四天高强度集训",
			"startDate": "2026-11-28",
			"endDate": "2026-12-01",
			"tasks": [
				{"date": "2026-11-28", "title": "模块一", "durationMinutes": 300},
				{"date": "2026-11-28", "title": "模块二", "durationMinutes": 300},
				{"date": "2026-11-28", "title": "模块三", "durationMinutes": 300},
				{"date": "2026-11-28", "title": "模块四", "durationMinutes": 300}
			],
			"knowledgeTags": []
		}
	}`
	result, err := srv.executePlanCreate(context.Background(), "usr_1", raw)
	if err != nil {
		t.Fatalf("executePlanCreate() error = %v", err)
	}
	created := result.(plan.Plan)
	if created.Status != plan.StatusPending {
		t.Fatalf("created.Status = %s, want %s", created.Status, plan.StatusPending)
	}
	if !created.IsLongTerm {
		t.Fatalf("created.IsLongTerm = false, want true")
	}
	if len(created.Tasks) != 4 {
		t.Fatalf("len(created.Tasks) = %d, want 4", len(created.Tasks))
	}
	// First two tasks fit (09:00-14:00, 14:00-19:00); remaining tasks exceed 24:00 and omit clock times.
	if created.Tasks[0].StartTime != "09:00" || created.Tasks[0].EndTime != "14:00" {
		t.Fatalf("task[0] time = %s-%s, want 09:00-14:00", created.Tasks[0].StartTime, created.Tasks[0].EndTime)
	}
	if created.Tasks[1].StartTime != "14:00" || created.Tasks[1].EndTime != "19:00" {
		t.Fatalf("task[1] time = %s-%s, want 14:00-19:00", created.Tasks[1].StartTime, created.Tasks[1].EndTime)
	}
	for _, idx := range []int{2, 3} {
		if created.Tasks[idx].StartTime != "" || created.Tasks[idx].EndTime != "" {
			t.Fatalf("overflow task[%d] time = %q-%q, want empty", idx, created.Tasks[idx].StartTime, created.Tasks[idx].EndTime)
		}
	}
}

func TestExecutePlanUpdateMapsDoneAndPendingStatuses(t *testing.T) {
	now := time.Date(2026, 11, 26, 8, 0, 0, 0, time.UTC)
	srv := newTestPlanToolServer(t, now)

	createRaw := `{
		"draft": {
			"title": "今日复习",
			"startDate": "2026-11-26",
			"endDate": "2026-11-26",
			"tasks": [{"date": "2026-11-26", "title": "梳理错题", "durationMinutes": 30}],
			"knowledgeTags": []
		}
	}`
	createdRes, err := srv.executePlanCreate(context.Background(), "usr_1", createRaw)
	if err != nil {
		t.Fatalf("executePlanCreate() error = %v", err)
	}
	created := createdRes.(plan.Plan)

	doneRes, err := srv.executePlanUpdate(
		context.Background(),
		"usr_1",
		`{"planPublicId":"`+created.PublicID+`","status":"DONE"}`,
	)
	if err != nil {
		t.Fatalf("executePlanUpdate(DONE) error = %v", err)
	}
	if donePlan := doneRes.(plan.Plan); donePlan.Status != plan.StatusCompleted {
		t.Fatalf("DONE status = %s, want %s", donePlan.Status, plan.StatusCompleted)
	}

	pendingRes, err := srv.executePlanUpdate(
		context.Background(),
		"usr_1",
		`{"planPublicId":"`+created.PublicID+`","status":"PENDING"}`,
	)
	if err != nil {
		t.Fatalf("executePlanUpdate(PENDING) error = %v", err)
	}
	if activePlan := pendingRes.(plan.Plan); activePlan.Status != plan.StatusInProgress {
		t.Fatalf("PENDING on active date status = %s, want %s", activePlan.Status, plan.StatusInProgress)
	}

	if _, err := srv.executePlanUpdate(
		context.Background(),
		"usr_1",
		`{"planPublicId":"`+created.PublicID+`","status":"BOGUS"}`,
	); !errors.Is(err, plan.ErrInvalidStatus) {
		t.Fatalf("BOGUS error = %v, want ErrInvalidStatus", err)
	}
}

func TestExecutePlanCreateHonorsExplicitTaskTimeSlots(t *testing.T) {
	now := time.Date(2026, 11, 28, 1, 0, 0, 0, time.FixedZone("CST", 8*3600))
	srv := newTestPlanToolServer(t, now)

	raw := `{
		"draft": {
			"title": "晚间 1 小时数学冲刺",
			"startDate": "2026-11-28",
			"endDate": "2026-11-28",
			"tasks": [
				{"date": "2026-11-28", "title": "错题回顾", "durationMinutes": 20, "startTime": "19:00", "endTime": "19:20"},
				{"date": "2026-11-28", "title": "专题练习", "durationMinutes": 40, "startTime": "19:20", "endTime": "20:00"}
			],
			"knowledgeTags": ["导数"]
		}
	}`
	result, err := srv.executePlanCreate(context.Background(), "usr_1", raw)
	if err != nil {
		t.Fatalf("executePlanCreate() error = %v", err)
	}
	created := result.(plan.Plan)
	if len(created.Tasks) != 2 {
		t.Fatalf("len(created.Tasks) = %d, want 2", len(created.Tasks))
	}
	if created.Tasks[0].StartTime != "19:00" || created.Tasks[0].EndTime != "19:20" {
		t.Fatalf("task[0] time = %s-%s, want 19:00-19:20", created.Tasks[0].StartTime, created.Tasks[0].EndTime)
	}
	if created.Tasks[1].StartTime != "19:20" || created.Tasks[1].EndTime != "20:00" {
		t.Fatalf("task[1] time = %s-%s, want 19:20-20:00", created.Tasks[1].StartTime, created.Tasks[1].EndTime)
	}
}
