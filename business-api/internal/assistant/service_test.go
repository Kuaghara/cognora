package assistant_test

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/assistant/assistantfake"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
)

type syncClock struct {
	mu  sync.Mutex
	now time.Time
}

func newSyncClock(t time.Time) *syncClock { return &syncClock{now: t.UTC()} }

func (c *syncClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.now
}

func (c *syncClock) Advance(d time.Duration) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.now = c.now.Add(d)
}

type stubSpaceLoader struct {
	mu      sync.Mutex
	byActor map[string]assistant.SpaceInfo
}

func (s *stubSpaceLoader) LoadSpace(_ context.Context, actor, spaceID string) (assistant.SpaceInfo, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	sp, ok := s.byActor[actor]
	if !ok {
		return assistant.SpaceInfo{}, apperr.ErrNoActiveSpace
	}
	if spaceID != "" && spaceID != sp.SpacePublicID {
		return assistant.SpaceInfo{}, apperr.ErrNotFound
	}
	return sp, nil
}

type stubPlanApprover struct {
	mu          sync.Mutex
	created     []assistant.ApprovedPlanInput
	deleted     []string
	createErr   error
	deleteErr   error
	previewInfo assistant.PlanDeleteInfo
}

func (p *stubPlanApprover) CreateApprovedPlan(
	_ context.Context,
	_ string,
	in assistant.ApprovedPlanInput,
) (assistant.ApprovedPlanResult, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.createErr != nil {
		return assistant.ApprovedPlanResult{}, p.createErr
	}
	p.created = append(p.created, in)
	return assistant.ApprovedPlanResult{
		PlanPublicID: "pln-approved-1",
		Title:        in.Title,
		StartDate:    in.StartDate.Format("2006-01-02"),
		EndDate:      in.EndDate.Format("2006-01-02"),
		TaskCount:    len(in.Tasks),
	}, nil
}

func (p *stubPlanApprover) DeleteApprovedPlan(_ context.Context, _, planID string) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.deleteErr != nil {
		return p.deleteErr
	}
	p.deleted = append(p.deleted, planID)
	return nil
}

func (p *stubPlanApprover) PreviewDeletePlan(_ context.Context, _, planID string) (assistant.PlanDeleteInfo, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.previewInfo.PlanPublicID != "" {
		return p.previewInfo, nil
	}
	return assistant.PlanDeleteInfo{
		PlanPublicID: planID,
		Title:        "待删高数计划",
		StartDate:    "2026-12-05",
		EndDate:      "2026-12-10",
		TaskCount:    6,
	}, nil
}

type turnCall struct {
	Req ai.ExecuteTurnReq
}

type turnAIStub struct {
	*aifake.Fake
	mu      sync.Mutex
	reqs    []ai.ExecuteTurnReq
	handler func(ctx context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error
}

func (a *turnAIStub) setHandler(
	fn func(ctx context.Context, call turnCall, emit func(ev, field, val string)) error,
) {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.handler = func(ctx context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		return fn(ctx, turnCall{Req: req}, func(ev, field, val string) {
			he := ai.HarnessEvent{Event: ev, Field: field, RequestID: req.RequestID, RunID: req.RunID}
			switch ev {
			case "delta":
				he.Delta = val
			case "stage":
				he.Stage = val
			default:
				he.ResultJSON = val
			}
			_ = onEvent(he)
		})
	}
}

func (a *turnAIStub) setRawHandler(
	fn func(ctx context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error,
) {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.handler = fn
}

func (a *turnAIStub) ExecuteTurn(
	ctx context.Context,
	req ai.ExecuteTurnReq,
	onEvent func(ai.HarnessEvent) error,
) error {
	a.mu.Lock()
	a.reqs = append(a.reqs, req)
	h := a.handler
	a.mu.Unlock()
	if h != nil {
		return h(ctx, req, onEvent)
	}
	return a.Fake.ExecuteTurn(ctx, req, onEvent)
}

func setupAssistantEnv(
	t *testing.T,
	clk *syncClock,
	cfg assistant.StreamCfg,
) (*assistant.Service, *assistantfake.Repo, *turnAIStub, *stubPlanApprover, *redisfake.Fake) {
	t.Helper()
	repo := assistantfake.New()
	spaces := &stubSpaceLoader{byActor: map[string]assistant.SpaceInfo{
		"usr-1": {
			UserID: 1, SpaceID: 10, UserPublicID: "usr-1", SpacePublicID: "sp-10",
			Name: "考研空间", TemplateType: "考研", AssistantName: "知间助教",
		},
		"usr-2": {
			UserID: 2, SpaceID: 20, UserPublicID: "usr-2", SpacePublicID: "sp-20",
			Name: "四级空间", TemplateType: "四六级", AssistantName: "英语教练",
		},
		"usr-1-sp2": {
			UserID: 1, SpaceID: 11, UserPublicID: "usr-1", SpacePublicID: "sp-11",
			Name: "跨空间", TemplateType: "自定义", AssistantName: "助教",
		},
	}}
	plans := &stubPlanApprover{}
	aiStub := &turnAIStub{Fake: aifake.New()}
	cache := redisfake.New(clk)
	svc := assistant.NewService(assistant.Deps{
		Repo:   repo,
		Spaces: spaces,
		Plans:  plans,
		AI:     aiStub,
		Cache:  cache,
		Cfg:    cfg,
		Clock:  clk,
	})
	return svc, repo, aiStub, plans, cache
}

func drainStream(ctx context.Context, h *assistant.StreamHandle) ([]assistant.StreamEvent, error) {
	var out []assistant.StreamEvent
	err := h.Stream(ctx, func(ev assistant.StreamEvent) error {
		out = append(out, ev)
		return nil
	})
	return out, err
}

func TestConversationCRUDIsolationAndCursorPagination(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, _, _, _, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()

	if _, err := svc.CreateConversation(ctx, "no-space", assistant.CreateConvInput{}); !errors.Is(
		err,
		apperr.ErrNoActiveSpace,
	) {
		t.Fatalf("CreateConversation(no-space) error = %v, want 4091", err)
	}
	c1, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{})
	if err != nil || c1.Title != assistant.DefaultConvTitle {
		t.Fatalf("CreateConversation(c1) = (%+v, %v)", c1, err)
	}
	clk.Advance(time.Second)
	c2, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "英语作文"})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := svc.GetConversation(ctx, "usr-2", c1.ID); !errors.Is(err, assistant.ErrConvNotFound) {
		t.Fatalf("cross-user GetConversation error = %v, want 4040", err)
	}
	if _, err := svc.GetConversation(ctx, "usr-1-sp2", c1.ID); !errors.Is(err, assistant.ErrConvNotFound) {
		t.Fatalf("cross-space GetConversation error = %v, want 4040", err)
	}

	page1, err := svc.ListConversations(ctx, "usr-1", assistant.ListConvFilter{Limit: 1})
	if err != nil || len(page1.Items) != 1 || !page1.HasNext || page1.NextCursor == nil {
		t.Fatalf("ListConversations(p1) = (%+v, %v)", page1, err)
	}
	page2, err := svc.ListConversations(ctx, "usr-1", assistant.ListConvFilter{Limit: 1, Cursor: *page1.NextCursor})
	if err != nil || len(page2.Items) != 1 || page2.HasNext || page2.Items[0].ID == c2.ID {
		t.Fatalf("ListConversations(p2) = (%+v, %v)", page2, err)
	}
	renamed, err := svc.RenameConversation(ctx, "usr-1", c1.ID, "高数复习")
	if err != nil || renamed.Title != "高数复习" {
		t.Fatalf("RenameConversation() = (%+v, %v)", renamed, err)
	}
}

func TestConvCacheMemoryAnd7TableHardDelete(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, repo, aiStub, _, cache := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()

	c1, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "全表级联"})
	if err != nil {
		t.Fatal(err)
	}
	aiStub.setRawHandler(func(_ context.Context, _ ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		_ = onEvent(ai.HarnessEvent{Event: "tool_call", Field: "plan_query", ResultJSON: `{"range":"THIS_WEEK"}`})
		_ = onEvent(ai.HarnessEvent{Event: "tool_result", Field: "plan_query", ResultJSON: `{"items":[]}`})
		_ = onEvent(ai.HarnessEvent{
			Event: "input_required", Field: "APPROVAL",
			ResultJSON: `{"kind":"APPROVAL","toolName":"plan_generate","arguments":{"goal":"数学","dateRange":3}}`,
		})
		return nil
	})
	h, err := svc.SendMessage(ctx, "usr-1", c1.ID, assistant.SendMsgInput{
		Content: "制定三天数学计划", ClientMessageID: "cm-del-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := drainStream(ctx, h); err != nil {
		t.Fatal(err)
	}
	if _, hit, _ := cache.GetConvCtx(ctx, c1.ID); !hit {
		t.Fatalf("expected conv_ctx Redis cache hit before delete")
	}
	if _, err := svc.SaveMemory(ctx, "usr-1", assistant.SaveMemoryInput{
		SourceConversationID: &c1.ID,
		MemoryType:           "weak_point",
		ContentJSON:          json.RawMessage(`{"topic":"定积分"}`),
	}); err != nil {
		t.Fatal(err)
	}
	if mems, err := svc.ListMemory(ctx, "usr-1", "weak_point", 10); err != nil || len(mems) != 1 {
		t.Fatalf("ListMemory() = (%+v, %v)", mems, err)
	}
	if mPage, err := svc.ListMessages(ctx, "usr-1", c1.ID, assistant.ListMsgFilter{Limit: 10}); err != nil ||
		len(mPage.Items) != 1 {
		t.Fatalf("ListMessages() = (%+v, %v)", mPage, err)
	}
	if err := svc.DeleteConversation(ctx, "usr-1", c1.ID); err != nil {
		t.Fatal(err)
	}
	if _, hit, _ := cache.GetConvCtx(ctx, c1.ID); hit {
		t.Fatalf("expected DeleteConversation to invalidate Redis conv_ctx")
	}
	for tbl, count := range repo.TableCounts() {
		if count != 0 {
			t.Fatalf("table %s still has %d rows after hard delete", tbl, count)
		}
	}
}

func TestDecoupledDisconnectConflictAndIdempotency(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, repo, aiStub, _, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()
	conv, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{})
	if err != nil {
		t.Fatal(err)
	}

	release := make(chan struct{})
	inFlight := make(chan struct{}, 1)
	aiStub.setRawHandler(func(c context.Context, _ ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		select {
		case inFlight <- struct{}{}:
		default:
		}
		_ = onEvent(ai.HarnessEvent{Event: "delta", Field: "reply", Delta: "第一段"})
		select {
		case <-release:
		case <-c.Done():
			return c.Err()
		}
		_ = onEvent(ai.HarnessEvent{
			Event: "final", ResultJSON: `{"reply":"第一段第二段","model":"deepseek-flash"}`,
			InputTokens: 200, OutputTokens: 80, CacheHitTokens: 150,
		})
		return nil
	})

	reqCtx, disconnectClient := context.WithCancel(ctx)
	h, err := svc.SendMessage(reqCtx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content:         "请帮我推导洛必达法则适用条件并举反例说明常见误区",
		ClientMessageID: "cm-decouple-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	<-inFlight

	if _, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "并发消息", ClientMessageID: "cm-conflict-2",
	}); !errors.Is(err, assistant.ErrActiveRunConflict) {
		t.Fatalf("concurrent active run error = %v, want 4093", err)
	}
	hDup, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "请帮我推导洛必达法则适用条件并举反例说明常见误区", ClientMessageID: "cm-decouple-1",
	})
	if err != nil || hDup.RunID != h.RunID {
		t.Fatalf("idempotent SendMessage = (%+v, %v), want run %s", hDup, err, h.RunID)
	}

	// Client disconnects mid-stream; background Run must keep running until completion.
	disconnectClient()
	_, _ = drainStream(reqCtx, h)
	close(release)

	hReconnect, err := svc.Subscribe(ctx, "usr-1", h.RunID, 0)
	if err != nil {
		t.Fatal(err)
	}
	got, err := drainStream(ctx, hReconnect)
	if err != nil || len(got) == 0 || got[len(got)-1].Event != "done" {
		t.Fatalf("reconnect stream = (%+v, %v), want done", got, err)
	}
	run, err := repo.GetRun(ctx, 1, h.RunID)
	if err != nil || run.Status != assistant.RunCompleted || run.CacheHitTokens == nil || *run.CacheHitTokens != 150 {
		t.Fatalf("persisted run = (%+v, %v)", run, err)
	}
	if detail, err := svc.GetConversation(ctx, "usr-1", conv.ID); err != nil ||
		len([]rune(detail.Title)) != assistant.AutoTitleRunes {
		t.Fatalf("expected 20-rune auto-title, got %+v (%v)", detail, err)
	}
}

func TestCancelRunAndDBCommitFailureEmitsError(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, repo, aiStub, _, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()
	conv, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "取消与落库失败"})
	if err != nil {
		t.Fatal(err)
	}

	started := make(chan struct{}, 1)
	aiStub.setRawHandler(func(c context.Context, _ ai.ExecuteTurnReq, _ func(ai.HarnessEvent) error) error {
		select {
		case started <- struct{}{}:
		default:
		}
		<-c.Done()
		return c.Err()
	})
	hCancel, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "长任务", ClientMessageID: "cm-cancel-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	<-started
	if _, err := svc.CancelRun(ctx, "usr-2", hCancel.RunID); !errors.Is(err, assistant.ErrRunNotFound) {
		t.Fatalf("cross-user CancelRun error = %v, want 4040", err)
	}
	cancelledRun, err := svc.CancelRun(ctx, "usr-1", hCancel.RunID)
	if err != nil || cancelledRun.Status != assistant.RunCancelled {
		t.Fatalf("CancelRun() = (%+v, %v), want CANCELLED", cancelledRun, err)
	}
	cancelEvents, _ := drainStream(ctx, hCancel)
	if len(cancelEvents) == 0 || cancelEvents[len(cancelEvents)-1].Event != "cancelled" {
		t.Fatalf("expected cancelled event, got %+v", cancelEvents)
	}

	// DB commit failure must emit error and NEVER emit final/done.
	aiStub.setRawHandler(func(_ context.Context, _ ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"不应发done"}`})
		return nil
	})
	repo.FailAssistantMsgErr = errors.New("disk full")
	hFail, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "触发写库失败", ClientMessageID: "cm-dbfail-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	failEvents, _ := drainStream(ctx, hFail)
	repo.FailAssistantMsgErr = nil
	for _, ev := range failEvents {
		if ev.Event == "final" || ev.Event == "done" {
			t.Fatalf("DB commit failure MUST NOT emit final/done: %+v", failEvents)
		}
	}
	if len(failEvents) == 0 || failEvents[len(failEvents)-1].Event != "error" {
		t.Fatalf("expected error terminal event on DB failure, got %+v", failEvents)
	}
}

func TestShutdownMarksRunningInterrupted(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, repo, aiStub, _, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()

	conv, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "停机测试"})
	if err != nil {
		t.Fatal(err)
	}
	started := make(chan struct{}, 1)
	aiStub.setRawHandler(func(c context.Context, _ ai.ExecuteTurnReq, _ func(ai.HarnessEvent) error) error {
		select {
		case started <- struct{}{}:
		default:
		}
		<-c.Done()
		return c.Err()
	})
	h, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "正在生成", ClientMessageID: "cm-shutdown-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	<-started

	if err := svc.Shutdown(ctx); err != nil {
		t.Fatalf("Shutdown() error = %v", err)
	}
	run, err := repo.GetRun(ctx, 1, h.RunID)
	if err != nil || run.Status != assistant.RunInterrupted {
		t.Fatalf("after Shutdown run = (%+v, %v), want INTERRUPTED", run, err)
	}
	if cAfter, err := repo.GetConv(ctx, 1, 10, conv.ID); err != nil || cAfter.ActiveRunID != nil {
		t.Fatalf("expected active_run_id cleared after Shutdown, got %+v", cAfter.ActiveRunID)
	}
}

func TestResumeInputStateAndDeadlineGuards(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, _, aiStub, _, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()
	conv, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "追问守卫"})
	if err != nil {
		t.Fatal(err)
	}

	aiStub.setRawHandler(func(_ context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		if req.TurnMode == ai.TurnNewMessage {
			_ = onEvent(ai.HarnessEvent{
				Event:      "input_required",
				Field:      "INPUT",
				ResultJSON: `{"kind":"INPUT","prompt":"你每天能学多久？","reason":"missing_duration"}`,
			})
			return nil
		}
		_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"已按每天2小时安排"}`})
		return nil
	})
	h1, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "安排学习", ClientMessageID: "cm-wait-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	pauseEvs, _ := drainStream(ctx, h1)
	if len(pauseEvs) == 0 || pauseEvs[len(pauseEvs)-1].Event != "input_required" {
		t.Fatalf("expected input_required, got %+v", pauseEvs)
	}
	badVer := uint64(999)
	if _, err := svc.ResumeInput(ctx, "usr-1", conv.ID, h1.RunID, assistant.ResumeInputReq{
		Content: "2小时", ClientMessageID: "cm-wait-2", ExpectedStateVersion: &badVer,
	}); !errors.Is(err, assistant.ErrInvalidRunState) {
		t.Fatalf("wrong state_version error = %v, want 4095", err)
	}
	goodVer := uint64(2)
	hRes, err := svc.ResumeInput(ctx, "usr-1", conv.ID, h1.RunID, assistant.ResumeInputReq{
		Content: "每天2小时", ClientMessageID: "cm-wait-2", ExpectedStateVersion: &goodVer,
	})
	if err != nil || hRes.RunID != h1.RunID {
		t.Fatalf("ResumeInput() = (%+v, %v), want same runId", hRes, err)
	}
	_, _ = drainStream(ctx, hRes)

	// Expired waiting_deadline marks run EXPIRED and returns 4095.
	h2, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "再来一次", ClientMessageID: "cm-wait-3",
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, h2)
	clk.Advance(31 * time.Minute)
	if _, err := svc.ResumeInput(ctx, "usr-1", conv.ID, h2.RunID, assistant.ResumeInputReq{
		Content: "迟到的回复", ClientMessageID: "cm-wait-4",
	}); !errors.Is(err, assistant.ErrInputExpired) {
		t.Fatalf("expired ResumeInput error = %v, want 4095", err)
	}
}

func TestApprovalLifecycleTamperDuplicateAndExpiry(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, repo, aiStub, plans, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()
	conv, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "审批流"})
	if err != nil {
		t.Fatal(err)
	}

	aiStub.setRawHandler(func(_ context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		if req.TurnMode == ai.TurnApprovalSummary {
			_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"计划创建完成"}`})
			return nil
		}
		_ = onEvent(ai.HarnessEvent{
			Event: "input_required",
			Field: "APPROVAL",
			ResultJSON: `{"kind":"APPROVAL","toolName":"plan_generate",` +
				`"arguments":{"goal":"线代冲刺","dateRange":3,"taskCountPerDay":2,"durationMinutes":45}}`,
		})
		return nil
	})
	hApp, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "生成三天线代计划", ClientMessageID: "cm-app-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, hApp)

	if det, err := svc.GetConversation(ctx, "usr-1", conv.ID); err != nil ||
		det.PendingApproval == nil || det.PendingApproval.SequenceNo != 1 {
		t.Fatalf("GetConversation(WAITING_APPROVAL) = (%+v, %v)", det, err)
	}
	paOrig, err := repo.GetLatestPending(ctx, hApp.RunID)
	if err != nil {
		t.Fatal(err)
	}
	repo.SetPendingHash(hApp.RunID, 1, strings.Repeat("0", 64))
	if _, err := svc.ResolveApproval(ctx, "usr-1", conv.ID, hApp.RunID, assistant.ApproveInput{
		Decision: assistant.ActionApprove, SequenceNo: 1,
	}); !errors.Is(err, assistant.ErrApprovalTampered) {
		t.Fatalf("tampered approval error = %v, want 4095", err)
	}
	repo.SetPendingHash(hApp.RunID, 1, paOrig.PayloadHash)

	hSum, err := svc.ResolveApproval(ctx, "usr-1", conv.ID, hApp.RunID, assistant.ApproveInput{
		Decision: assistant.ActionApprove, SequenceNo: 1,
	})
	if err != nil {
		t.Fatalf("ResolveApproval(APPROVE) error = %v", err)
	}
	sumEvents, _ := drainStream(ctx, hSum)
	if len(plans.created) != 1 || len(plans.created[0].Tasks) != 6 || sumEvents[len(sumEvents)-1].Event != "done" {
		t.Fatalf("approval result unexpected: plans=%d events=%+v", len(plans.created), sumEvents)
	}
	if _, err := svc.ResolveApproval(ctx, "usr-1", conv.ID, hApp.RunID, assistant.ApproveInput{
		Decision: assistant.ActionApprove, SequenceNo: 1,
	}); !errors.Is(err, assistant.ErrInvalidRunState) {
		t.Fatalf("duplicate APPROVE error = %v, want 4095", err)
	}

	hExp, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "再来个计划", ClientMessageID: "cm-exp-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, hExp)
	clk.Advance(16 * time.Minute)
	if _, err := svc.ResolveApproval(ctx, "usr-1", conv.ID, hExp.RunID, assistant.ApproveInput{
		Decision: assistant.ActionApprove, SequenceNo: 1,
	}); !errors.Is(err, assistant.ErrApprovalExpired) {
		t.Fatalf("expired approval error = %v, want 4095", err)
	}
}

func TestDeltaCoalescingAndDeleteApprovalApproveReject(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, _, aiStub, plans, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{
		MergeInterval: 40 * time.Millisecond,
	})
	ctx := context.Background()

	conv, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "合并与删计划"})
	if err != nil {
		t.Fatal(err)
	}

	aiStub.setRawHandler(func(_ context.Context, _ ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		for _, ch := range []string{"你", "好", "，", "知", "间"} {
			_ = onEvent(ai.HarnessEvent{Event: "delta", Field: "reply", Delta: ch})
		}
		_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"你好，知间"}`})
		return nil
	})
	hCoal, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "打招呼", ClientMessageID: "cm-coal-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	evs, err := drainStream(ctx, hCoal)
	if err != nil {
		t.Fatal(err)
	}
	var deltaTexts []string
	for _, ev := range evs {
		if ev.Event == "delta" {
			deltaTexts = append(deltaTexts, ev.Delta)
		}
	}
	if len(deltaTexts) != 1 || deltaTexts[0] != "你好，知间" {
		t.Fatalf("expected 5 rapid chunks coalesced into 1 delta, got %+v", deltaTexts)
	}

	aiStub.setRawHandler(func(_ context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		if req.TurnMode == ai.TurnApprovalSummary {
			_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"处理完成"}`})
			return nil
		}
		_ = onEvent(ai.HarnessEvent{
			Event:      "input_required",
			Field:      "APPROVAL",
			ResultJSON: `{"kind":"APPROVAL","toolName":"plan_delete_preview","arguments":{"planPublicId":"pln-99"}}`,
		})
		return nil
	})
	hRej, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "删掉计划 pln-99", ClientMessageID: "cm-del-rej",
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, hRej)
	hRejDone, err := svc.ResolveApproval(ctx, "usr-1", conv.ID, hRej.RunID, assistant.ApproveInput{
		Decision: assistant.ActionReject, SequenceNo: 1,
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, hRejDone)
	if len(plans.deleted) != 0 {
		t.Fatalf("REJECT must not delete plan, deleted=%v", plans.deleted)
	}

	hDel, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "再次删除 pln-99", ClientMessageID: "cm-del-ok",
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, hDel)
	hDelDone, err := svc.ResolveApproval(ctx, "usr-1", conv.ID, hDel.RunID, assistant.ApproveInput{
		Decision: assistant.ActionApprove, SequenceNo: 1,
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, hDelDone)
	if len(plans.deleted) != 1 || plans.deleted[0] != "pln-99" {
		t.Fatalf("APPROVE plan_delete_preview deleted=%v, want [pln-99]", plans.deleted)
	}
}
