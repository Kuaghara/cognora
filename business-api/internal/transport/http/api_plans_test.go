package httptransport

import (
	"context"
	"encoding/json"
	"net/http"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/observability"
	"github.com/Kuaghara/complection/business-api/internal/plan"
	"github.com/Kuaghara/complection/business-api/internal/security"
)

func TestPlanRoutesUseAuthenticatedIdentityAndReturnExpectedDTOs(t *testing.T) {
	createdAt := time.Date(2026, 11, 21, 8, 0, 0, 0, time.UTC)
	startDate := time.Date(2026, 11, 17, 0, 0, 0, 0, time.UTC)
	endDate := time.Date(2026, 11, 23, 0, 0, 0, 0, time.UTC)
	item := plan.Plan{
		PublicID:    "00000000000000000000000001",
		UserID:      "usr_token",
		SpaceID:     "space-1",
		Title:       "考研冲刺周计划",
		Description: "复盘线代与英语阅读",
		PlanType:    "EXAM",
		StartDate:   startDate,
		EndDate:     endDate,
		Status:      plan.StatusInProgress,
		Source:      plan.SourceManual,
		Tasks: []plan.Task{{
			PublicID:     "00000000000000000000000002",
			PlanPublicID: "00000000000000000000000001",
			Title:        "线性代数错题复盘",
			Date:         startDate,
			StartTime:    "08:00",
			EndTime:      "09:00",
			Type:         "REVIEW",
			Note:         "矩阵与向量",
			PlanStatus:   plan.StatusInProgress,
		}},
		CreatedAt: createdAt,
		UpdatedAt: createdAt.Add(time.Hour),
	}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{
		UserPublicID: "usr_token",
		Username:     "demo",
	}}

	t.Run("week", func(t *testing.T) {
		plans := &fakePlanService{weekResult: plan.WeekView{
			WeekStart: startDate,
			WeekEnd:   endDate,
			Tasks:     append([]plan.Task(nil), item.Tasks...),
		}}
		handler := newPlanTestRouter(t, plans, verifier)

		response := apiPerformRequest(
			t,
			handler,
			http.MethodGet,
			"/api/plans/week?weekStart=2026-11-17&userId=usr_attacker",
			"",
			"access-token",
			"req-plan-week",
		)
		envelope := apiAssertCode(t, response, http.StatusOK, apiCodeOK)
		if plans.weekCalls != 1 || plans.lastActor != "usr_token" {
			t.Fatalf("week calls/actor = %d/%q", plans.weekCalls, plans.lastActor)
		}
		if plans.lastWeekStart == nil || !plans.lastWeekStart.Equal(startDate) {
			t.Fatalf("weekStart = %v, want %v", plans.lastWeekStart, startDate)
		}
		var data weekPlansDTO
		if err := json.Unmarshal(envelope.Data, &data); err != nil {
			t.Fatalf("decode week response: %v", err)
		}
		if data.WeekStart != "2026-11-17" || data.WeekEnd != "2026-11-23" || len(data.Tasks) != 1 {
			t.Fatalf("week response = %+v", data)
		}
		if data.Tasks[0].PublicID != item.Tasks[0].PublicID || data.Tasks[0].Status != "IN_PROGRESS" {
			t.Fatalf("week task response = %+v", data.Tasks[0])
		}
	})

	t.Run("create", func(t *testing.T) {
		plans := &fakePlanService{createResult: item}
		handler := newPlanTestRouter(t, plans, verifier)
		body := `{
			"title":"考研冲刺周计划",
			"description":"复盘线代与英语阅读",
			"planType":"EXAM",
			"startDate":"2026-11-17",
			"endDate":"2026-11-23",
			"tasks":[{
				"title":"线性代数错题复盘",
				"date":"2026-11-17",
				"startTime":"08:00",
				"endTime":"09:00",
				"type":"REVIEW",
				"note":"矩阵与向量"
			}]
		}`

		response := apiPerformRequest(
			t,
			handler,
			http.MethodPost,
			"/api/plans?userId=usr_attacker",
			body,
			"access-token",
			"req-plan-create",
		)
		envelope := apiAssertCode(t, response, http.StatusOK, apiCodeOK)
		if plans.createCalls != 1 || plans.lastActor != "usr_token" {
			t.Fatalf("create calls/actor = %d/%q", plans.createCalls, plans.lastActor)
		}
		if plans.lastCreateInput.Source != plan.SourceManual ||
			plans.lastCreateInput.Title != "考研冲刺周计划" ||
			len(plans.lastCreateInput.Tasks) != 1 {
			t.Fatalf("create input = %+v", plans.lastCreateInput)
		}
		if !plans.lastCreateInput.StartDate.Equal(startDate) ||
			!plans.lastCreateInput.Tasks[0].Date.Equal(startDate) {
			t.Fatalf("create dates = %+v", plans.lastCreateInput)
		}
		var data planDTO
		if err := json.Unmarshal(envelope.Data, &data); err != nil {
			t.Fatalf("decode create response: %v", err)
		}
		if data.PublicID != item.PublicID || data.Status != "IN_PROGRESS" || len(data.Tasks) != 1 {
			t.Fatalf("create response = %+v", data)
		}
	})

	t.Run("patch", func(t *testing.T) {
		plans := &fakePlanService{updateResult: item}
		handler := newPlanTestRouter(t, plans, verifier)
		body := `{
			"title":"更新后的计划",
			"status":"IN_PROGRESS",
			"tasks":[{
				"publicId":"00000000000000000000000002",
				"title":"英语阅读",
				"date":"2026-11-18",
				"startTime":"19:30",
				"endTime":"20:30",
				"type":"READING",
				"isCompleted":true
			}]
		}`

		response := apiPerformRequest(
			t,
			handler,
			http.MethodPatch,
			"/api/plans/00000000000000000000000001?userId=usr_attacker",
			body,
			"access-token",
			"req-plan-patch",
		)
		apiAssertCode(t, response, http.StatusOK, apiCodeOK)
		if plans.updateCalls != 1 || plans.lastActor != "usr_token" ||
			plans.lastPlanID != "00000000000000000000000001" {
			t.Fatalf("update calls/actor/plan = %d/%q/%q", plans.updateCalls, plans.lastActor, plans.lastPlanID)
		}
		if plans.lastUpdateInput.Title == nil || *plans.lastUpdateInput.Title != "更新后的计划" {
			t.Fatalf("update title = %v", plans.lastUpdateInput.Title)
		}
		if plans.lastUpdateInput.Tasks == nil || len(*plans.lastUpdateInput.Tasks) != 1 {
			t.Fatalf("update tasks = %v", plans.lastUpdateInput.Tasks)
		}
		task := (*plans.lastUpdateInput.Tasks)[0]
		if task.PublicID != "00000000000000000000000002" || !task.IsCompleted {
			t.Fatalf("update task = %+v", task)
		}
	})

	t.Run("delete", func(t *testing.T) {
		plans := &fakePlanService{}
		handler := newPlanTestRouter(t, plans, verifier)
		response := apiPerformRequest(
			t,
			handler,
			http.MethodDelete,
			"/api/plans/00000000000000000000000001?userId=usr_attacker",
			"",
			"access-token",
			"req-plan-delete",
		)
		envelope := apiAssertCode(t, response, http.StatusOK, apiCodeOK)
		if plans.deleteCalls != 1 || plans.lastActor != "usr_token" ||
			plans.lastPlanID != "00000000000000000000000001" {
			t.Fatalf("delete calls/actor/plan = %d/%q/%q", plans.deleteCalls, plans.lastActor, plans.lastPlanID)
		}
		var data deletePlanDTO
		if err := json.Unmarshal(envelope.Data, &data); err != nil {
			t.Fatalf("decode delete response: %v", err)
		}
		if !data.Deleted || data.PublicID != "00000000000000000000000001" {
			t.Fatalf("delete response = %+v", data)
		}
	})
}

func TestPlanRoutesRequireBearerBeforeCallingService(t *testing.T) {
	plans := &fakePlanService{}
	handler := newPlanTestRouter(t, plans, &fakeAccessTokenVerifier{})
	tests := []struct {
		name   string
		method string
		path   string
		body   string
	}{
		{name: "week", method: http.MethodGet, path: "/api/plans/week"},
		{
			name:   "create",
			method: http.MethodPost,
			path:   "/api/plans",
			body:   `{"title":"计划","planType":"EXAM","startDate":"2026-11-17","endDate":"2026-11-23"}`,
		},
		{
			name:   "patch",
			method: http.MethodPatch,
			path:   "/api/plans/00000000000000000000000001",
			body:   `{"title":"更新"}`,
		},
		{
			name:   "delete",
			method: http.MethodDelete,
			path:   "/api/plans/00000000000000000000000001",
		},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			response := apiPerformRequest(t, handler, test.method, test.path, test.body, "", "")
			apiAssertCode(t, response, http.StatusUnauthorized, apiCodeUnauthenticated)
		})
	}
	if plans.weekCalls+plans.createCalls+plans.updateCalls+plans.deleteCalls != 0 {
		t.Fatal("plan service was called without authentication")
	}
}

func TestPlanErrorMapping(t *testing.T) {
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	tests := []struct {
		name       string
		method     string
		path       string
		body       string
		serviceErr error
		wantStatus int
		wantCode   int
	}{
		{
			name:       "no active space",
			method:     http.MethodGet,
			path:       "/api/plans/week",
			serviceErr: plan.ErrNoActiveSpace,
			wantStatus: http.StatusConflict,
			wantCode:   apiCodeNoActiveSpace,
		},
		{
			name:       "cross user or missing plan",
			method:     http.MethodPatch,
			path:       "/api/plans/00000000000000000000000001",
			body:       `{"title":"更新"}`,
			serviceErr: plan.ErrPlanNotFound,
			wantStatus: http.StatusNotFound,
			wantCode:   apiCodeNotFound,
		},
		{
			name:       "invalid task input",
			method:     http.MethodPost,
			path:       "/api/plans",
			body:       `{"title":"计划","planType":"EXAM","startDate":"2026-11-17","endDate":"2026-11-23"}`,
			serviceErr: plan.ErrInvalidTask,
			wantStatus: http.StatusBadRequest,
			wantCode:   apiCodeInvalid,
		},
		{
			name:       "invalid week",
			method:     http.MethodGet,
			path:       "/api/plans/week?weekStart=2026-11-17",
			serviceErr: plan.ErrInvalidWeekStart,
			wantStatus: http.StatusBadRequest,
			wantCode:   apiCodeInvalid,
		},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			plans := &fakePlanService{
				weekErr:   test.serviceErr,
				createErr: test.serviceErr,
				updateErr: test.serviceErr,
			}
			handler := newPlanTestRouter(t, plans, verifier)
			response := apiPerformRequest(t, handler, test.method, test.path, test.body, "access-token", "")
			apiAssertCode(t, response, test.wantStatus, test.wantCode)
		})
	}
}

func TestInjectedSecurityMiddlewareRunsAfterBearerAuthentication(t *testing.T) {
	var events []observability.AuditEvent
	middleware, err := NewSecurityMiddleware(SecurityMiddlewareOptions{
		Clock:        middlewareTestClock{now: time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)},
		RateLimitRPS: 1,
		AuditWriter: observability.AuditWriterFunc(func(_ context.Context, event observability.AuditEvent) error {
			events = append(events, event)
			return nil
		}),
	})
	if err != nil {
		t.Fatalf("NewSecurityMiddleware() error = %v", err)
	}
	plans := &fakePlanService{weekResult: plan.WeekView{
		WeekStart: time.Date(2026, 11, 17, 0, 0, 0, 0, time.UTC),
		WeekEnd:   time.Date(2026, 11, 23, 0, 0, 0, 0, time.UTC),
	}}
	dependencies := apiTestDependencies(
		&fakeAuthService{},
		&fakeSpaceService{},
		&fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_rate"}},
	)
	dependencies.Plans = plans
	dependencies.Security = middleware
	handler := apiNewTestRouterWithDependencies(t, dependencies)

	first := apiPerformRequest(t, handler, http.MethodGet, "/api/plans/week", "", "access-token", "req-secure-1")
	apiAssertCode(t, first, http.StatusOK, apiCodeOK)
	second := apiPerformRequest(t, handler, http.MethodGet, "/api/plans/week", "", "access-token", "req-secure-2")
	apiAssertCode(t, second, http.StatusTooManyRequests, apiCodeRateLimited)
	unauthenticated := apiPerformRequest(t, handler, http.MethodGet, "/api/plans/week", "", "", "req-secure-3")
	apiAssertCode(t, unauthenticated, http.StatusUnauthorized, apiCodeUnauthenticated)

	if plans.weekCalls != 1 {
		t.Fatalf("week calls = %d, want 1", plans.weekCalls)
	}
	if len(events) != 2 {
		t.Fatalf("audit events = %d, want 2", len(events))
	}
	for _, event := range events {
		if event.UserPublicID != "usr_rate" {
			t.Fatalf("audit principal = %q, want usr_rate", event.UserPublicID)
		}
	}
	if events[1].Status != http.StatusTooManyRequests || events[1].Result != "rate_limited" {
		t.Fatalf("rate limit audit = %+v", events[1])
	}
}

func TestAPIRouterValidatesTicketAndPlanDependencies(t *testing.T) {
	base := apiTestDependencies(
		&fakeAuthService{},
		&fakeSpaceService{},
		&fakeAccessTokenVerifier{},
	)
	withoutTickets := base
	withoutTickets.Tickets = nil
	if _, err := NewAPIRouter(withoutTickets); err == nil {
		t.Fatal("NewAPIRouter() accepted a nil ticket service")
	}
	withoutPlans := base
	withoutPlans.Plans = nil
	if _, err := NewAPIRouter(withoutPlans); err == nil {
		t.Fatal("NewAPIRouter() accepted a nil plan service")
	}
}

func newPlanTestRouter(
	t *testing.T,
	plans *fakePlanService,
	verifier AccessTokenVerifier,
) http.Handler {
	t.Helper()
	dependencies := apiTestDependencies(&fakeAuthService{}, &fakeSpaceService{}, verifier)
	dependencies.Plans = plans
	return apiNewTestRouterWithDependencies(t, dependencies)
}

type fakePlanService struct {
	weekResult   plan.WeekView
	createResult plan.Plan
	updateResult plan.Plan

	weekErr   error
	createErr error
	updateErr error
	deleteErr error

	weekCalls   int
	createCalls int
	updateCalls int
	deleteCalls int

	lastActor       string
	lastPlanID      string
	lastTaskID      string
	lastRangeStart  time.Time
	lastRangeEnd    time.Time
	lastWeekStart   *time.Time
	lastCreateInput plan.CreateInput
	lastUpdateInput plan.UpdateInput
}

func (f *fakePlanService) Week(
	_ context.Context,
	actorUserID string,
	weekStart *time.Time,
) (plan.WeekView, error) {
	f.weekCalls++
	f.lastActor = actorUserID
	if weekStart != nil {
		value := *weekStart
		f.lastWeekStart = &value
	} else {
		f.lastWeekStart = nil
	}
	return f.weekResult, f.weekErr
}

func (f *fakePlanService) Create(
	_ context.Context,
	actorUserID string,
	input plan.CreateInput,
) (plan.Plan, error) {
	f.createCalls++
	f.lastActor = actorUserID
	f.lastCreateInput = input
	return f.createResult, f.createErr
}

func (f *fakePlanService) Range(
	_ context.Context,
	actorUserID string,
	start, end time.Time,
) (plan.WeekView, error) {
	f.lastActor = actorUserID
	f.lastRangeStart = start
	f.lastRangeEnd = end
	return f.weekResult, f.weekErr
}

func (f *fakePlanService) Update(
	_ context.Context,
	actorUserID, planPublicID string,
	input plan.UpdateInput,
) (plan.Plan, error) {
	f.updateCalls++
	f.lastActor = actorUserID
	f.lastPlanID = planPublicID
	f.lastUpdateInput = input
	return f.updateResult, f.updateErr
}

func (f *fakePlanService) ResolveTaskPlan(
	_ context.Context,
	_ string,
	taskPublicID string,
) (string, error) {
	return "", plan.ErrPlanNotFound
}
func (f *fakePlanService) SetTaskCompleted(
	_ context.Context,
	actorUserID, planPublicID, taskPublicID string,
	completed bool,
) (plan.Task, error) {
	f.lastActor = actorUserID
	f.lastPlanID = planPublicID
	if f.updateErr != nil {
		return plan.Task{}, f.updateErr
	}
	for _, task := range f.updateResult.Tasks {
		if task.PublicID == taskPublicID {
			task.IsCompleted = completed
			return task, nil
		}
	}
	return plan.Task{}, plan.ErrPlanNotFound
}

func (f *fakePlanService) Delete(_ context.Context, actorUserID, planPublicID string) error {
	f.deleteCalls++
	f.lastActor = actorUserID
	f.lastPlanID = planPublicID
	return f.deleteErr
}

func (f *fakePlanService) DeleteTask(
	_ context.Context,
	actorUserID, planPublicID, taskPublicID string,
) error {
	f.deleteCalls++
	f.lastActor = actorUserID
	f.lastPlanID = planPublicID
	f.lastTaskID = taskPublicID
	return f.deleteErr
}

var _ plan.Service = (*fakePlanService)(nil)

