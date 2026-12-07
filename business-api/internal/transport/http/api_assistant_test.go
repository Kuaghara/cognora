package httptransport_test

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/assistant/assistantfake"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	httptransport "github.com/Kuaghara/cognora/business-api/internal/transport/http"
)

type httpSpaceLoader struct{}

func (httpSpaceLoader) LoadSpace(_ context.Context, actor, _ string) (assistant.SpaceInfo, error) {
	if actor == "usr-1" {
		return assistant.SpaceInfo{
			UserID: 1, SpaceID: 10, UserPublicID: "usr-1", SpacePublicID: "sp-10",
			Name: "考研空间", TemplateType: "考研", AssistantName: "知间助教",
		}, nil
	}
	return assistant.SpaceInfo{}, apperr.ErrNoActiveSpace
}

type httpPlanApprover struct {
	mu      sync.Mutex
	created int
}

func (p *httpPlanApprover) CreateApprovedPlan(
	_ context.Context,
	_ string,
	in assistant.ApprovedPlanInput,
) (assistant.ApprovedPlanResult, error) {
	p.mu.Lock()
	p.created++
	p.mu.Unlock()
	return assistant.ApprovedPlanResult{
		PlanPublicID: "pln-http-1", Title: in.Title,
		StartDate: in.StartDate.Format("2006-01-02"), EndDate: in.EndDate.Format("2006-01-02"),
		TaskCount: len(in.Tasks),
	}, nil
}

func (p *httpPlanApprover) DeleteApprovedPlan(_ context.Context, _, _ string) error { return nil }
func (p *httpPlanApprover) PreviewDeletePlan(_ context.Context, _, id string) (assistant.PlanDeleteInfo, error) {
	return assistant.PlanDeleteInfo{PlanPublicID: id, Title: "计划"}, nil
}

type httpAIStub struct {
	*aifake.Fake
	mu      sync.Mutex
	handler func(ctx context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error
}

func (a *httpAIStub) setHandler(fn func(context.Context, ai.ExecuteTurnReq, func(ai.HarnessEvent) error) error) {
	a.mu.Lock()
	a.handler = fn
	a.mu.Unlock()
}

func (a *httpAIStub) ExecuteTurn(
	ctx context.Context,
	req ai.ExecuteTurnReq,
	onEvent func(ai.HarnessEvent) error,
) error {
	a.mu.Lock()
	h := a.handler
	a.mu.Unlock()
	if h != nil {
		return h(ctx, req, onEvent)
	}
	return a.Fake.ExecuteTurn(ctx, req, onEvent)
}

func setupAssistantHTTP(
	t *testing.T,
	cfg assistant.StreamCfg,
	hb time.Duration,
) (*httptransport.API, string, *httpAIStub, *httpPlanApprover) {
	t.Helper()
	clk := cognorautil.RealClock{}
	signer, err := security.NewAccessSigner([]byte("0123456789abcdef0123456789abcdef"), 15*time.Minute, clk)
	if err != nil {
		t.Fatal(err)
	}
	tok, err := signer.SignAccess("usr-1")
	if err != nil {
		t.Fatal(err)
	}
	aiStub := &httpAIStub{Fake: aifake.New()}
	plans := &httpPlanApprover{}
	rCache := redisfake.New(clk)
	asvc := assistant.NewService(assistant.Deps{
		Repo:   assistantfake.New(),
		Spaces: httpSpaceLoader{},
		Plans:  plans,
		AI:     aiStub,
		Cache:  rCache,
		Cfg:    cfg,
		Clock:  clk,
	})
	api := httptransport.NewAPI(nil, clk)
	api.MountBusinessRoutes(httptransport.RoutesDeps{
		Assistant:            asvc,
		Verifier:             signer,
		Redis:                rCache,
		SSEHeartbeatInterval: hb,
	})
	return api, "Bearer " + tok, aiStub, plans
}

func doAuthReq(t *testing.T, h http.Handler, method, path, auth string, body any) *httptest.ResponseRecorder {
	t.Helper()
	var buf bytes.Buffer
	if body != nil {
		if err := json.NewEncoder(&buf).Encode(body); err != nil {
			t.Fatal(err)
		}
	}
	req := httptest.NewRequest(method, path, &buf)
	req.Header.Set("Content-Type", "application/json")
	if auth != "" {
		req.Header.Set("Authorization", auth)
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func TestAssistantHTTPConversationsStreamReconnectAndCancel(t *testing.T) {
	api, auth, aiStub, _ := setupAssistantHTTP(t, assistant.StreamCfg{
		MergeInterval:  5 * time.Millisecond,
		MaxBufferBytes: 350,
	}, 25*time.Millisecond)
	r := api.Router()

	// 1. Create, list, rename conversation.
	rec := doAuthReq(t, r, http.MethodPost, "/api/assistant/conversations", auth, map[string]any{
		"spaceId": "sp-10", "title": "高数助学",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("create conv status=%d body=%s", rec.Code, rec.Body.String())
	}
	var env struct {
		Data struct {
			ID string `json:"id"`
		} `json:"data"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &env); err != nil || env.Data.ID == "" {
		t.Fatalf("decode create conv: %v body=%s", err, rec.Body.String())
	}
	convID := env.Data.ID

	// 2. Send stream generating >350B deltas to trigger eviction + heartbeat, verify id: <seq>.
	aiStub.setHandler(func(_ context.Context, _ ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		for i := 0; i < 6; i++ {
			_ = onEvent(ai.HarnessEvent{Event: "delta", Field: "reply", Delta: strings.Repeat("a", 80)})
			time.Sleep(10 * time.Millisecond)
		}
		_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"完整回复内容","model":"deepseek-flash"}`})
		return nil
	})
	recStream := doAuthReq(t, r, http.MethodPost, "/api/assistant/conversations/"+convID+"/messages/stream", auth,
		map[string]any{"content": "请总结极限求法", "clientMessageId": "cm-http-1"})
	body := recStream.Body.String()
	if recStream.Code != http.StatusOK || !strings.Contains(body, "id: 1\nevent: start") ||
		!strings.Contains(body, "event: final") || !strings.Contains(body, "event: done") ||
		!strings.Contains(body, "event: heartbeat") {
		t.Fatalf("unexpected send stream body:\n%s", body)
	}

	// Grab runId from conversation detail.
	detRec := doAuthReq(t, r, http.MethodGet, "/api/assistant/conversations/"+convID, auth, nil)
	var detEnv struct {
		Data struct {
			LastRunID string `json:"lastRunId"`
		} `json:"data"`
	}
	_ = json.Unmarshal(detRec.Body.Bytes(), &detEnv)
	runID := detEnv.Data.LastRunID

	// 3. Reconnect via Last-Event-ID: 1 (evicted < minSeq) -> stage(resyncing) -> final + done.
	subReq := httptest.NewRequest(http.MethodGet, "/api/assistant/runs/"+runID+"/stream", nil)
	subReq.Header.Set("Authorization", auth)
	subReq.Header.Set("Last-Event-ID", "1")
	subRec := httptest.NewRecorder()
	r.ServeHTTP(subRec, subReq)
	subBody := subRec.Body.String()
	if subRec.Code != http.StatusOK || !strings.Contains(subBody, `"stage":"resyncing"`) ||
		!strings.Contains(subBody, "完整回复内容") || !strings.Contains(subBody, "event: done") {
		t.Fatalf("unexpected resyncing reconnect body:\n%s", subBody)
	}

	// 4. Cancel an active Run via POST /api/assistant/runs/{runId}/cancel.
	started := make(chan struct{}, 1)
	aiStub.setHandler(func(c context.Context, _ ai.ExecuteTurnReq, _ func(ai.HarnessEvent) error) error {
		select {
		case started <- struct{}{}:
		default:
		}
		<-c.Done()
		return c.Err()
	})
	doneSend := make(chan struct{})
	tg := cognorautil.NewTaskGroup(nil)
	tg.Go(context.Background(), "http-send-cancel", func(_ context.Context) {
		defer close(doneSend)
		_ = doAuthReq(t, r, http.MethodPost, "/api/assistant/conversations/"+convID+"/messages/stream", auth,
			map[string]any{"content": "长任务", "clientMessageId": "cm-http-cancel"})
	})
	<-started
	det2 := doAuthReq(t, r, http.MethodGet, "/api/assistant/conversations/"+convID, auth, nil)
	var activeEnv struct {
		Data struct {
			ActiveRunID string `json:"activeRunId"`
		} `json:"data"`
	}
	_ = json.Unmarshal(det2.Body.Bytes(), &activeEnv)
	cancelRec := doAuthReq(t, r, http.MethodPost, "/api/assistant/runs/"+activeEnv.Data.ActiveRunID+"/cancel", auth, nil)
	if cancelRec.Code != http.StatusOK || !strings.Contains(cancelRec.Body.String(), `"status":"CANCELLED"`) {
		t.Fatalf("cancel status=%d body=%s", cancelRec.Code, cancelRec.Body.String())
	}
	<-doneSend
	tg.Wait()
}

func TestAssistantHTTPResumeAndApprovalRoutes(t *testing.T) {
	cfg := assistant.StreamCfg{MergeInterval: 5 * time.Millisecond}
	api, auth, aiStub, plans := setupAssistantHTTP(t, cfg, time.Second)
	r := api.Router()

	rec := doAuthReq(t, r, http.MethodPost, "/api/assistant/conversations", auth, map[string]any{"title": "审批与追问"})
	var env struct {
		Data struct {
			ID string `json:"id"`
		} `json:"data"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &env)
	convID := env.Data.ID

	// Pause for INPUT -> resume via POST /api/assistant/runs/{runId}/resume/stream.
	aiStub.setHandler(func(_ context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		if req.TurnMode == ai.TurnNewMessage {
			_ = onEvent(ai.HarnessEvent{
				Event: "input_required", Field: "INPUT", ResultJSON: `{"kind":"INPUT","prompt":"目标天数？"}`,
			})
			return nil
		}
		if req.TurnMode == ai.TurnResumeInput {
			_ = onEvent(ai.HarnessEvent{
				Event: "input_required", Field: "APPROVAL",
				ResultJSON: `{"kind":"APPROVAL","toolName":"plan_generate","arguments":{"goal":"数学","dateRange":3}}`,
			})
			return nil
		}
		_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"计划已落地"}`})
		return nil
	})
	_ = doAuthReq(t, r, http.MethodPost, "/api/assistant/conversations/"+convID+"/messages/stream", auth,
		map[string]any{"content": "做计划", "clientMessageId": "cm-r-1"})
	detRec := doAuthReq(t, r, http.MethodGet, "/api/assistant/conversations/"+convID, auth, nil)
	var det struct {
		Data struct {
			ActiveRunID string `json:"activeRunId"`
		} `json:"data"`
	}
	_ = json.Unmarshal(detRec.Body.Bytes(), &det)
	runID := det.Data.ActiveRunID

	resRec := doAuthReq(t, r, http.MethodPost, "/api/assistant/runs/"+runID+"/resume/stream", auth, map[string]any{
		"conversationId": convID, "content": "3天", "clientMessageId": "cm-r-2",
	})
	if resRec.Code != http.StatusOK || !strings.Contains(resRec.Body.String(), `"kind":"APPROVAL"`) {
		t.Fatalf("resume stream status=%d body=%s", resRec.Code, resRec.Body.String())
	}

	// Approve via POST /api/assistant/runs/{runId}/approvals/1/stream.
	appRec := doAuthReq(t, r, http.MethodPost, "/api/assistant/runs/"+runID+"/approvals/1/stream", auth, map[string]any{
		"conversationId": convID, "decision": "APPROVE",
	})
	if appRec.Code != http.StatusOK || !strings.Contains(appRec.Body.String(), "计划已落地") ||
		!strings.Contains(appRec.Body.String(), "event: done") {
		t.Fatalf("approval stream status=%d body=%s", appRec.Code, appRec.Body.String())
	}
	if plans.created != 1 {
		t.Fatalf("expected 1 created plan, got %d", plans.created)
	}
}

func TestAssistantHTTPCRUDMemoryAndBadAfterSeq(t *testing.T) {
	cfg := assistant.StreamCfg{MergeInterval: 5 * time.Millisecond}
	api, auth, _, _ := setupAssistantHTTP(t, cfg, time.Second)
	r := api.Router()

	rec := doAuthReq(t, r, http.MethodPost, "/api/assistant/conversations", auth, map[string]any{"title": "原名"})
	var env struct {
		Data struct {
			ID string `json:"id"`
		} `json:"data"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &env)
	convID := env.Data.ID

	rRec := doAuthReq(t, r, http.MethodPatch, "/api/assistant/conversations/"+convID, auth,
		map[string]any{"title": "新标题"})
	if rRec.Code != http.StatusOK || !strings.Contains(rRec.Body.String(), "新标题") {
		t.Fatalf("rename failed: %d %s", rRec.Code, rRec.Body.String())
	}
	lRec := doAuthReq(t, r, http.MethodGet, "/api/assistant/conversations", auth, nil)
	if lRec.Code != http.StatusOK || !strings.Contains(lRec.Body.String(), `"nextCursor":""`) {
		t.Fatalf("list convs failed: %d %s", lRec.Code, lRec.Body.String())
	}
	mRec := doAuthReq(t, r, http.MethodPut, "/api/assistant/memory", auth, map[string]any{
		"memoryType": "preference", "content": map[string]any{"style": "concise"},
	})
	if mRec.Code != http.StatusOK {
		t.Fatalf("save memory failed: %d %s", mRec.Code, mRec.Body.String())
	}
	mlRec := doAuthReq(t, r, http.MethodGet, "/api/assistant/memory?memoryType=preference", auth, nil)
	if mlRec.Code != http.StatusOK || !strings.Contains(mlRec.Body.String(), "concise") {
		t.Fatalf("list memory failed: %d %s", mlRec.Code, mlRec.Body.String())
	}
	badSeq := doAuthReq(t, r, http.MethodGet, "/api/assistant/runs/run-x/stream?after_seq=-1", auth, nil)
	if badSeq.Code != http.StatusBadRequest || !strings.Contains(badSeq.Body.String(), `"code":4000`) {
		t.Fatalf("bad after_seq failed: %d %s", badSeq.Code, badSeq.Body.String())
	}
	delRec := doAuthReq(t, r, http.MethodDelete, "/api/assistant/conversations/"+convID, auth, nil)
	if delRec.Code != http.StatusOK || !strings.Contains(delRec.Body.String(), `"deleted":true`) {
		t.Fatalf("delete conv failed: %d %s", delRec.Code, delRec.Body.String())
	}
	goneRec := doAuthReq(t, r, http.MethodGet, "/api/assistant/conversations/"+convID, auth, nil)
	if goneRec.Code != http.StatusNotFound {
		t.Fatalf("deleted conv still found: %d %s", goneRec.Code, goneRec.Body.String())
	}
}

func TestAssistantHTTPDisconnectNoCancelAndCanonicalApproval(t *testing.T) {
	cfg := assistant.StreamCfg{MergeInterval: 5 * time.Millisecond}
	api, auth, aiStub, plans := setupAssistantHTTP(t, cfg, time.Second)
	r := api.Router()

	rec := doAuthReq(t, r, http.MethodPost, "/api/assistant/conversations", auth, map[string]any{"title": "断连重连"})
	var env struct {
		Data struct {
			ID string `json:"id"`
		} `json:"data"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &env)
	convID := env.Data.ID

	gate := make(chan struct{})
	started := make(chan struct{}, 1)
	aiStub.setHandler(func(_ context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		if req.TurnMode == ai.TurnNewMessage {
			select {
			case started <- struct{}{}:
			default:
			}
			<-gate
			_ = onEvent(ai.HarnessEvent{
				Event: "input_required", Field: "APPROVAL",
				ResultJSON: `{"kind":"APPROVAL","toolName":"plan_generate","arguments":{"goal":"英语","dateRange":2}}`,
			})
			return nil
		}
		_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"主路径审批完成"}`})
		return nil
	})
	reqCtx, cancelReq := context.WithCancel(context.Background())
	sendReq := httptest.NewRequest(http.MethodPost, "/api/assistant/conversations/"+convID+"/messages/stream",
		strings.NewReader(`{"content":"断连不取消","clientMessageId":"cm-disc-1"}`)).WithContext(reqCtx)
	sendReq.Header.Set("Content-Type", "application/json")
	sendReq.Header.Set("Authorization", auth)
	sendDone := make(chan struct{})
	tg := cognorautil.NewTaskGroup(nil)
	tg.Go(context.Background(), "http-disconnect-send", func(_ context.Context) {
		defer close(sendDone)
		r.ServeHTTP(httptest.NewRecorder(), sendReq)
	})
	<-started
	cancelReq()
	<-sendDone
	tg.Wait()

	detRec := doAuthReq(t, r, http.MethodGet, "/api/assistant/conversations/"+convID, auth, nil)
	var det struct {
		Data struct {
			ActiveRunID string `json:"activeRunId"`
		} `json:"data"`
	}
	_ = json.Unmarshal(detRec.Body.Bytes(), &det)
	runID := det.Data.ActiveRunID
	close(gate)
	subRec := doAuthReq(t, r, http.MethodGet, "/api/assistant/runs/"+runID+"/stream?after_seq=1", auth, nil)
	if subRec.Code != http.StatusOK || !strings.Contains(subRec.Body.String(), `"kind":"APPROVAL"`) {
		t.Fatalf("reconnect after disconnect failed: %d %s", subRec.Code, subRec.Body.String())
	}

	appRec := doAuthReq(t, r, http.MethodPost,
		"/api/assistant/conversations/"+convID+"/runs/"+runID+"/approval", auth,
		map[string]any{"decision": "APPROVE", "sequenceNo": 1})
	if appRec.Code != http.StatusOK || !strings.Contains(appRec.Body.String(), "主路径审批完成") {
		t.Fatalf("canonical approval failed: %d %s", appRec.Code, appRec.Body.String())
	}
	if plans.created != 1 {
		t.Fatalf("expected 1 created plan, got %d", plans.created)
	}
	msgRec := doAuthReq(t, r, http.MethodGet, "/api/assistant/conversations/"+convID+"/messages", auth, nil)
	if msgRec.Code != http.StatusOK || !strings.Contains(msgRec.Body.String(), "断连不取消") {
		t.Fatalf("list messages failed: %d %s", msgRec.Code, msgRec.Body.String())
	}
}
