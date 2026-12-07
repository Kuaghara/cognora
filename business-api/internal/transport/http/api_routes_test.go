package httptransport_test

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/auth"
	"github.com/Kuaghara/cognora/business-api/internal/auth/authfake"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/photo"
	"github.com/Kuaghara/cognora/business-api/internal/photo/photofake"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
	"github.com/Kuaghara/cognora/business-api/internal/plan/planfake"
	"github.com/Kuaghara/cognora/business-api/internal/reading"
	"github.com/Kuaghara/cognora/business-api/internal/reading/readingfake"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
	"github.com/Kuaghara/cognora/business-api/internal/recite/recitefake"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation/recommendationfake"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
	"github.com/Kuaghara/cognora/business-api/internal/report"
	"github.com/Kuaghara/cognora/business-api/internal/report/reportfake"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	"github.com/Kuaghara/cognora/business-api/internal/space"
	"github.com/Kuaghara/cognora/business-api/internal/space/spacefake"
	httptransport "github.com/Kuaghara/cognora/business-api/internal/transport/http"
	"github.com/Kuaghara/cognora/business-api/internal/user"
	"github.com/Kuaghara/cognora/business-api/internal/user/userfake"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook/wrongbookfake"
)

type stubPinger struct{ err error }

func (p stubPinger) Ping(context.Context) error { return p.err }

type httpSpaceAdapter struct{ s *space.Service }

func (a httpSpaceAdapter) ResolveActiveSpace(ctx context.Context, uid string) (string, error) {
	return a.s.ResolveActiveSpaceID(ctx, uid)
}

func (a httpSpaceAdapter) ResolveActiveSpaceID(ctx context.Context, uid string) (string, error) {
	return a.s.ResolveActiveSpaceID(ctx, uid)
}

func (a httpSpaceAdapter) ResolveSpace(ctx context.Context, uid, sid string) (space.ResolvedSpace, error) {
	return a.s.ResolveSpace(ctx, uid, sid)
}

type fullHTTPEnv struct {
	api         *httptransport.API
	clk         *cognorautil.FixedClock
	redis       *redisfake.Fake
	ai          *aifake.Fake
	token       string
	userID      string
	spaceID     string
	materialID  string
	recRepo     *recommendationfake.Store
	reportRepo  *reportfake.Store
	readingRepo *readingfake.Store
}

func newFullHTTPEnv(t *testing.T, dbPing, redisPing httptransport.Pinger) *fullHTTPEnv {
	t.Helper()
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	rStore := redisfake.New(clk)
	aiSvc := seedFakeAI()
	signer, err := security.NewAccessSigner([]byte(strings.Repeat("k", 32)), 15*time.Minute, clk)
	if err != nil {
		t.Fatal(err)
	}
	uRepo := userfake.New()
	uSvc := user.NewService(uRepo, clk)
	spSvc := space.NewService(space.Deps{Repo: spacefake.New(), Users: uRepo, Cache: rStore, Clock: clk})
	spAdp := httpSpaceAdapter{s: spSvc}
	authSvc := auth.NewService(auth.Deps{
		Users: uRepo, Tokens: authfake.New(), Redis: rStore, Spaces: spAdp, Signer: signer, Clock: clk,
	})
	planSvc := plan.NewService(plan.Deps{Repo: planfake.New(), Spaces: spAdp, Clock: clk})
	photoSvc, err := photo.NewService(photo.Deps{
		Repo: photofake.New(), Spaces: spAdp, Refs: rStore, AI: aiSvc, Clock: clk,
	})
	if err != nil {
		t.Fatal(err)
	}
	reciteSvc, err := recite.NewService(recite.Deps{
		Repo: recitefake.New(), Spaces: spAdp, Tickets: rStore, AI: aiSvc, Clock: clk,
	})
	if err != nil {
		t.Fatal(err)
	}
	wbRepo := wrongbookfake.New()
	wbSvc, err := wrongbook.NewService(wrongbook.Deps{Repo: wbRepo, Spaces: spAdp, AI: aiSvc, Clock: clk})
	if err != nil {
		t.Fatal(err)
	}
	recRepo := recommendationfake.New(clk)
	recSvc, err := recommendation.NewService(recommendation.Deps{
		Repo: recRepo, Spaces: spAdp, AI: aiSvc, Clock: clk,
	})
	if err != nil {
		t.Fatal(err)
	}
	repRepo := reportfake.New()
	repSvc, err := report.NewService(report.Deps{Repo: repRepo, Spaces: spAdp, AI: aiSvc, Clock: clk})
	if err != nil {
		t.Fatal(err)
	}
	readRepo := readingfake.New(clk)
	readSvc, err := reading.NewService(reading.Deps{Repo: readRepo, Spaces: spAdp, AI: aiSvc})
	if err != nil {
		t.Fatal(err)
	}

	logger := slog.New(slog.NewTextHandler(io.Discard, nil))
	api := httptransport.NewAPI(logger, clk)
	api.MountBusinessRoutes(httptransport.RoutesDeps{
		Auth: authSvc, User: uSvc, Space: spSvc, Plan: planSvc, Photo: photoSvc,
		Recite: reciteSvc, WrongBook: wbSvc, Recommend: recSvc, Report: repSvc, Reading: readSvc,
		Verifier: signer, Redis: rStore, DBPing: dbPing, RedisPing: redisPing,
		AuthRateRPS: 100, GeneralRateRPS: 200, Logger: logger,
	})
	env := &fullHTTPEnv{
		api: api, clk: clk, redis: rStore, ai: aiSvc,
		recRepo: recRepo, reportRepo: repRepo, readingRepo: readRepo,
	}
	seedAuthAndSpace(t, env, authSvc, spSvc)
	return env
}

func seedFakeAI() *aifake.Fake {
	aiSvc := aifake.New()
	solveJSON := `{"questionText":"求 2x+3=7","answer":"x=2","analysis":"移项得 2x=4",` +
		`"knowledgeTags":["方程"],"resultSource":"SERVER_AI"}`
	judgeJSON := `{"isCorrect":true,"score":100,"errorType":"NONE",` +
		`"explanation":"完全正确","analysis":"与参考解一致","knowledgeTags":["方程"],"resultSource":"SERVER_AI"}`
	aiSvc.SolveEvents = []ai.FeatureEvent{
		{Event: "meta", Stage: "received"},
		{Event: "progress", Stage: "ocr"},
		{Event: "delta", Field: "analysis", Delta: "步骤"},
		{Event: "final", ResultJSON: solveJSON},
		{Event: "done"},
	}
	aiSvc.JudgeEvents = []ai.FeatureEvent{
		{Event: "progress", Stage: "judge"},
		{Event: "final", ResultJSON: judgeJSON},
		{Event: "done"},
	}
	conf := 0.95
	aiSvc.StreamChunks = []ai.ASRChunk{
		{Sequence: 1, Text: "天地玄黄", Confidence: &conf, IsFinal: true},
	}
	aiSvc.RecResp = ai.RecommendResp{
		Source: "AI",
		Items: []ai.RecommendItem{{
			Question: "练习题 1", AnswerText: "答案 1",
			KnowledgeTags: []string{"方程"}, Reason: "巩固", Priority: 4,
		}},
	}
	aiSvc.ReportEvents = []ai.HarnessEvent{
		{Event: "delta", Field: "interpretation", Delta: "本周学习稳步推进。"},
		{Event: "done"},
	}
	aiSvc.ReaderEvents = []ai.HarnessEvent{
		{Event: "delta", Field: "reply", Delta: "这段核心意思是..."},
		{Event: "done"},
	}
	aiSvc.CorrectResp = ai.CorrectTextResp{
		RawText:       "求2x十3=7",
		CorrectedText: "求2x+3=7",
		Corrections:   []ai.TextCorrection{{From: "十", To: "+", Type: "TYPO"}},
		Confidence:    0.95,
	}
	return aiSvc
}

func seedAuthAndSpace(t *testing.T, env *fullHTTPEnv, authSvc *auth.Service, spSvc *space.Service) {
	t.Helper()
	ctx := context.Background()
	sess, err := authSvc.Register(ctx, auth.RegisterInput{
		Username: "alice", Password: "password123", DisplayName: "Alice", DeviceID: "dev-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	sp, err := spSvc.CreateAndActivate(ctx, sess.User.PublicID, space.CreateInput{
		Name: "考研数学", TemplateType: "考研",
	})
	if err != nil {
		t.Fatal(err)
	}
	env.token = sess.AccessToken
	env.userID = sess.User.PublicID
	env.spaceID = sp.PublicID
	env.recRepo.SetActiveSpace(env.userID, env.spaceID)
	env.reportRepo.SetActiveSpace(env.userID, env.spaceID)
	env.readingRepo.SetActiveSpace(env.userID, env.spaceID)
	matID := cognorautil.NewPublicID()
	env.materialID = matID
	env.readingRepo.SeedMaterial(env.userID, env.spaceID, reading.Material{
		PublicID: matID, Title: "高等数学讲义", SourceType: reading.SourceOfficial,
		ParseStatus: reading.StatusReady, Version: 1,
	}, []reading.Section{{
		PublicID: cognorautil.NewPublicID(), Index: 0, PageNo: 1,
		Title: "第一章 极限", Text: "极限的定义是微积分的基石。", Anchor: "sec_01",
	}}, reading.Progress{MaterialID: matID, Anchor: "sec_01"})
}

func doJSON(
	t *testing.T,
	handler http.Handler,
	method, path, token, idemKey string,
	body any,
) (*httptest.ResponseRecorder, map[string]any) {
	t.Helper()
	var buf bytes.Buffer
	if body != nil {
		if err := json.NewEncoder(&buf).Encode(body); err != nil {
			t.Fatal(err)
		}
	}
	req := httptest.NewRequest(method, path, &buf)
	req.Header.Set("Content-Type", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	if idemKey != "" {
		req.Header.Set("Idempotency-Key", idemKey)
	}
	rec := httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	var env map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &env)
	return rec, env
}

func TestHealthAndReadyzEndpoints(t *testing.T) {
	okEnv := newFullHTTPEnv(t, stubPinger{}, stubPinger{})
	rec, body := doJSON(t, okEnv.api.Router(), http.MethodGet, "/healthz", "", "", nil)
	if rec.Code != http.StatusOK || body["code"].(float64) != 0 {
		t.Fatalf("GET /healthz = (%d, %v)", rec.Code, body)
	}
	rec, _ = doJSON(t, okEnv.api.Router(), http.MethodGet, "/readyz", "", "", nil)
	if rec.Code != http.StatusOK {
		t.Fatalf("GET /readyz healthy = %d, want 200", rec.Code)
	}

	badEnv := newFullHTTPEnv(t, stubPinger{err: errors.New("db down")}, stubPinger{})
	rec, body = doJSON(t, badEnv.api.Router(), http.MethodGet, "/readyz", "", "", nil)
	if rec.Code != http.StatusServiceUnavailable || int(body["code"].(float64)) != apperr.CodeUpstreamDown {
		t.Fatalf("GET /readyz degraded = (%d, %v), want 503/5023", rec.Code, body)
	}
}

func TestSpacesDedup4092PlansWrongBookAndContentRoutes(t *testing.T) {
	env := newFullHTTPEnv(t, stubPinger{}, stubPinger{})
	h := env.api.Router()

	// 未认证请求返回 401/4010。
	rec, body := doJSON(t, h, http.MethodGet, "/api/spaces", "", "", nil)
	if rec.Code != http.StatusUnauthorized || int(body["code"].(float64)) != apperr.CodeUnauthenticated {
		t.Fatalf("unauth /api/spaces = (%d, %v)", rec.Code, body)
	}

	// 公开模板目录可访问。
	rec, _ = doJSON(t, h, http.MethodGet, "/api/spaces/templates", "", "", nil)
	if rec.Code != http.StatusOK {
		t.Fatalf("GET /api/spaces/templates = %d", rec.Code)
	}

	// 激活空间写接口防重：首次 200，相同 Idempotency-Key 重复提交返回 409 / 4092。
	actPath := "/api/spaces/" + env.spaceID + "/activate"
	rec, _ = doJSON(t, h, http.MethodPost, actPath, env.token, "idem-act-1", nil)
	if rec.Code != http.StatusOK {
		t.Fatalf("first activate = %d body=%s", rec.Code, rec.Body.String())
	}
	rec, body = doJSON(t, h, http.MethodPost, actPath, env.token, "idem-act-1", nil)
	if rec.Code != http.StatusConflict || int(body["code"].(float64)) != apperr.CodeDedupConflict {
		t.Fatalf("duplicate activate = (%d, %v), want 409/4092", rec.Code, body)
	}

	// 计划创建与周查询。
	rec, _ = doJSON(t, h, http.MethodPost, "/api/plans", env.token, "idem-plan-1", map[string]any{
		"title": "高数周计划", "planType": "STUDY",
		"startDate": "2026-12-04", "endDate": "2026-12-06",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("POST /api/plans = %d body=%s", rec.Code, rec.Body.String())
	}
	rec, _ = doJSON(t, h, http.MethodGet, "/api/plans/week?weekStart=2026-12-04", env.token, "", nil)
	if rec.Code != http.StatusOK {
		t.Fatalf("GET /api/plans/week = %d", rec.Code)
	}
}

func TestWrongBookRecommendReportReadingRoutes(t *testing.T) {
	env := newFullHTTPEnv(t, stubPinger{}, stubPinger{})
	h := env.api.Router()

	// 错题拍照直接收藏（不依赖 Redis TTL）+ OCR 纠错 + 知识点列表。
	rec, _ := doJSON(t, h, http.MethodPost, "/api/wrongbook/photo/add", env.token, "idem-wb-1", map[string]any{
		"itemId": "p_1", "sourceRecordId": "prob_1", "knowledgeTag": "方程",
		"questionText": "求2x十3=7", "correctAnswer": "x=2", "priority": 4,
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("POST /api/wrongbook/photo/add = %d body=%s", rec.Code, rec.Body.String())
	}
	rec, _ = doJSON(t, h, http.MethodPost, "/api/wrongbook/cleanup", env.token, "idem-clean-1", map[string]any{
		"rawText": "求2x十3=7", "sourceRecordId": "prob_1", "textKind": "QUESTION",
	})
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"autoApplied":true`) {
		t.Fatalf("POST /api/wrongbook/cleanup = %d body=%s", rec.Code, rec.Body.String())
	}
	rec, body := doJSON(t, h, http.MethodGet, "/api/knowledge-tags", env.token, "", nil)
	if rec.Code != http.StatusOK || !hasItemsField(body) {
		t.Fatalf("GET /api/knowledge-tags = (%d, %v), want data.items", rec.Code, body)
	}

	// 推荐生成与列表（必须包在 {"items": [...]} 兼容 EduApiClient.kt）、周报 JSON body 解读、阅读器快捷 AI。
	rec, _ = doJSON(t, h, http.MethodPost, "/api/recommendations/generate", env.token, "idem-rec-1", map[string]any{
		"knowledgeTags": []string{"方程"}, "count": 1, "source": "AI",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("POST /api/recommendations/generate = %d body=%s", rec.Code, rec.Body.String())
	}
	rec, body = doJSON(t, h, http.MethodGet, "/api/recommendations", env.token, "", nil)
	if rec.Code != http.StatusOK || !hasItemsField(body) {
		t.Fatalf("GET /api/recommendations = (%d, %v), want data.items", rec.Code, body)
	}
	rec, _ = doJSON(t, h, http.MethodPost, "/api/reports/weekly/interpret/stream", env.token, "", map[string]any{
		"weekStart": "2026-12-01",
	})
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "event: done") {
		t.Fatalf("report interpret SSE = %d body=%s", rec.Code, rec.Body.String())
	}
	qPath := "/api/reading/materials/" + env.materialID + "/quick-ai/stream"
	rec, _ = doJSON(t, h, http.MethodPost, qPath, env.token, "", map[string]any{
		"anchor": "sec_01", "selectedText": "极限的定义", "action": "EXPLAIN",
		"messages": []map[string]string{{"role": "user", "content": "再详细点"}},
	})
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "event: done") {
		t.Fatalf("reading quick-ai SSE = %d body=%s", rec.Code, rec.Body.String())
	}
	rec, _ = doJSON(t, h, http.MethodPost, "/api/reading/quick-ai/any/save-to-assistant", env.token, "", nil)
	if rec.Code != http.StatusNotFound {
		t.Fatalf("retired save-to-assistant status = %d, want 404", rec.Code)
	}
}

func hasItemsField(body map[string]any) bool {
	data, ok := body["data"].(map[string]any)
	if !ok {
		return false
	}
	_, ok = data["items"].([]any)
	return ok
}
