package plan_test

import (
	"context"
	"errors"
	"fmt"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/plan"
	"github.com/Kuaghara/complection/business-api/internal/plan/planfake"
)

func TestServiceCreateWeekPartialUpdateAndSoftDelete(t *testing.T) {
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	repository := planfake.NewRepository()
	repository.SetActiveSpace("usr_actor", "spc_primary")
	repository.SetActiveSpace("usr_other", "spc_other")
	svc := newPlanService(t, repository, func() time.Time { return now })

	created, err := svc.Create(context.Background(), "usr_actor", plan.CreateInput{
		Title:       "考研冲刺计划",
		Description: "保持节奏",
		PlanType:    "考研",
		StartDate:   date(2026, 11, 17),
		EndDate:     date(2026, 11, 23),
		Tasks: []plan.TaskInput{
			{
				Title:       "英语阅读",
				Date:        date(2026, 11, 18),
				StartTime:   "8:00",
				EndTime:     "09:00",
				Type:        "READING",
				IsCompleted: true,
			},
			{
				Title:     "高数复盘",
				Date:      date(2026, 11, 20),
				StartTime: "19:30",
				EndTime:   "21:00",
				Type:      "REVIEW",
			},
		},
	})
	if err != nil {
		t.Fatalf("Create() error = %v", err)
	}
	if len(created.PublicID) != 26 {
		t.Fatalf("plan public id = %q", created.PublicID)
	}
	if created.Status != plan.StatusInProgress {
		t.Fatalf("created status = %s, want %s", created.Status, plan.StatusInProgress)
	}
	if created.Source != plan.SourceManual {
		t.Fatalf("created source = %s", created.Source)
	}
	if len(created.Tasks) != 2 || len(created.Tasks[0].PublicID) != 26 {
		t.Fatalf("created tasks = %#v", created.Tasks)
	}
	if created.Tasks[0].StartTime != "08:00" {
		t.Fatalf("normalized start = %q", created.Tasks[0].StartTime)
	}

	week, err := svc.Week(context.Background(), "usr_actor", timePointer(date(2026, 11, 17)))
	if err != nil {
		t.Fatalf("Week() error = %v", err)
	}
	if !sameDate(week.WeekStart, date(2026, 11, 17)) || !sameDate(week.WeekEnd, date(2026, 11, 23)) {
		t.Fatalf("week range = %s..%s", week.WeekStart, week.WeekEnd)
	}
	if len(week.Tasks) != 2 || week.Tasks[0].Title != "英语阅读" || week.Tasks[1].Title != "高数复盘" {
		t.Fatalf("week tasks = %#v", week.Tasks)
	}
	if week.Tasks[0].PlanStatus != plan.StatusInProgress {
		t.Fatalf("week plan status = %s", week.Tasks[0].PlanStatus)
	}

	title := "调整后的计划"
	updated, err := svc.Update(context.Background(), "usr_actor", created.PublicID, plan.UpdateInput{Title: &title})
	if err != nil {
		t.Fatalf("Update() error = %v", err)
	}
	if updated.Title != title || updated.Description != "保持节奏" || len(updated.Tasks) != 2 {
		t.Fatalf("updated plan = %#v", updated)
	}

	repository.SetActiveSpace("usr_actor", "spc_secondary")
	if _, err := svc.Update(context.Background(), "usr_actor", created.PublicID, plan.UpdateInput{Title: &title}); !errors.Is(err, plan.ErrPlanNotFound) {
		t.Fatalf("cross-space Update() error = %v, want ErrPlanNotFound", err)
	}
	repository.SetActiveSpace("usr_actor", "spc_primary")
	if _, err := svc.Update(context.Background(), "usr_other", created.PublicID, plan.UpdateInput{Title: &title}); !errors.Is(err, plan.ErrPlanNotFound) {
		t.Fatalf("cross-user Update() error = %v, want ErrPlanNotFound", err)
	}

	if err := svc.Delete(context.Background(), "usr_actor", created.PublicID); err != nil {
		t.Fatalf("Delete() error = %v", err)
	}
	week, err = svc.Week(context.Background(), "usr_actor", timePointer(date(2026, 11, 17)))
	if err != nil {
		t.Fatalf("Week() after delete error = %v", err)
	}
	if len(week.Tasks) != 0 {
		t.Fatalf("week tasks after delete = %#v", week.Tasks)
	}
	if _, err := svc.Update(context.Background(), "usr_actor", created.PublicID, plan.UpdateInput{Title: &title}); !errors.Is(err, plan.ErrPlanNotFound) {
		t.Fatalf("Update() after delete error = %v, want ErrPlanNotFound", err)
	}
}

func TestServiceStatusesAndTaskReplacement(t *testing.T) {
	now := time.Date(2026, 11, 18, 10, 0, 0, 0, time.UTC)
	repository := planfake.NewRepository()
	repository.SetActiveSpace("usr_actor", "spc_primary")
	svc := newPlanService(t, repository, func() time.Time { return now })

	created, err := svc.Create(context.Background(), "usr_actor", plan.CreateInput{
		Title:     "阶段计划",
		PlanType:  "复习",
		StartDate: date(2026, 11, 17),
		EndDate:   date(2026, 11, 20),
		Tasks: []plan.TaskInput{{
			Title: "第一章",
			Date:  date(2026, 11, 18),
		}},
	})
	if err != nil {
		t.Fatalf("Create() error = %v", err)
	}
	if created.Status != plan.StatusInProgress {
		t.Fatalf("status = %s, want IN_PROGRESS", created.Status)
	}

	pendingPlan, err := svc.Create(context.Background(), "usr_actor", plan.CreateInput{
		Title:     "未来计划",
		PlanType:  "复习",
		StartDate: date(2026, 11, 22),
		EndDate:   date(2026, 11, 23),
	})
	if err != nil {
		t.Fatalf("Create() pending plan error = %v", err)
	}
	if pendingPlan.Status != plan.StatusPending {
		t.Fatalf("pending status = %s", pendingPlan.Status)
	}

	tasks := []plan.TaskInput{{
		Title:       "第一章",
		Date:        date(2026, 11, 18),
		IsCompleted: true,
	}}
	if _, err := svc.Update(context.Background(), "usr_actor", created.PublicID, plan.UpdateInput{Tasks: &tasks}); err != nil {
		t.Fatalf("complete task update error = %v", err)
	}
	current, err := repository.GetPlan(context.Background(), "usr_actor", "spc_primary", created.PublicID)
	if err != nil {
		t.Fatalf("GetPlan() error = %v", err)
	}
	if current.Status != plan.StatusCompleted {
		t.Fatalf("completed status = %s", current.Status)
	}

	now = time.Date(2026, 11, 25, 10, 0, 0, 0, time.UTC)
	overdueTasks := []plan.TaskInput{{
		Title: "逾期任务",
		Date:  date(2026, 11, 19),
	}}
	if _, err := svc.Update(context.Background(), "usr_actor", created.PublicID, plan.UpdateInput{Tasks: &overdueTasks}); err != nil {
		t.Fatalf("overdue task update error = %v", err)
	}
	current, err = repository.GetPlan(context.Background(), "usr_actor", "spc_primary", created.PublicID)
	if err != nil {
		t.Fatalf("GetPlan() after overdue error = %v", err)
	}
	if current.Status != plan.StatusOverdue {
		t.Fatalf("overdue status = %s", current.Status)
	}
}

func TestServiceRejectsInvalidRangeTasksAndMissingActiveSpace(t *testing.T) {
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	repository := planfake.NewRepository()
	svc := newPlanService(t, repository, func() time.Time { return now })

	if _, err := svc.Create(context.Background(), "usr_actor", plan.CreateInput{
		Title: "计划", PlanType: "考研",
		StartDate: date(2026, 11, 1), EndDate: date(2026, 11, 30),
	}); !errors.Is(err, plan.ErrNoActiveSpace) {
		t.Fatalf("Create() error = %v, want ErrNoActiveSpace", err)
	}

	repository.SetActiveSpace("usr_actor", "spc_primary")
	if _, err := svc.Create(context.Background(), "usr_actor", plan.CreateInput{
		Title: "计划", PlanType: "考研",
		StartDate: date(2026, 11, 1), EndDate: date(2026, 12, 1),
	}); !errors.Is(err, plan.ErrDateRangeTooLong) {
		t.Fatalf("long range error = %v, want ErrDateRangeTooLong", err)
	}
	if _, err := svc.Create(context.Background(), "usr_actor", plan.CreateInput{
		Title: "计划", PlanType: "考研",
		StartDate: date(2026, 11, 20), EndDate: date(2026, 11, 21),
		Tasks: []plan.TaskInput{{Title: "越界任务", Date: date(2026, 11, 22)}},
	}); !errors.Is(err, plan.ErrInvalidTask) {
		t.Fatalf("outside task error = %v, want ErrInvalidTask", err)
	}
	pending := plan.StatusPending
	if _, err := svc.Create(context.Background(), "usr_actor", plan.CreateInput{
		Title: "计划", PlanType: "考研",
		StartDate: date(2026, 11, 20), EndDate: date(2026, 11, 21),
		Status: pending,
	}); !errors.Is(err, plan.ErrInvalidStatus) {
		t.Fatalf("inconsistent status error = %v, want ErrInvalidStatus", err)
	}
}

func newPlanService(
	t *testing.T,
	repository plan.Repository,
	now func() time.Time,
) plan.Service {
	t.Helper()
	next := 0
	svc, err := plan.NewService(
		repository,
		plan.WithClock(now),
		plan.WithIDGenerator(func() (string, error) {
			next++
			return fmt.Sprintf("%026d", next), nil
		}),
	)
	if err != nil {
		t.Fatalf("NewService() error = %v", err)
	}
	return svc
}

func date(year int, month time.Month, day int) time.Time {
	return time.Date(year, month, day, 0, 0, 0, 0, time.UTC)
}

func timePointer(value time.Time) *time.Time {
	return &value
}

func sameDate(left, right time.Time) bool {
	return left.UTC().Format("2006-01-02") == right.UTC().Format("2006-01-02")
}
