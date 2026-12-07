package httptransport_test

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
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

func TestPhotoOCREndpointContract(t *testing.T) {
	env := newFullHTTPEnv(t, stubPinger{}, stubPinger{})
	env.ai.OCRResp = ai.OCRResp{
		RequestID:     "req-1",
		Engine:        "rapidocr+math",
		Model:         "pix2text-mfr",
		Text:          "2x + 3 = 7",
		Confidence:    0.97,
		MinConfidence: 0.92,
		InferenceMs:   38.5,
	}
	h := env.api.Router()
	imgB64 := base64.StdEncoding.EncodeToString([]byte("fake-png-bytes"))

	// 1. 严格对齐 EduApiClient.kt:134-156（含可选空 fileRef 兼容）。
	rec, body := doJSON(t, h, http.MethodPost, "/api/analyze/photo/ocr", env.token, "", map[string]any{
		"imageBase64": imgB64,
		"mimeType":    "image/png",
		"fileRef":     "",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("POST /api/analyze/photo/ocr = %d body=%s", rec.Code, rec.Body.String())
	}
	data, ok := body["data"].(map[string]any)
	if !ok {
		t.Fatalf("missing data field: %v", body)
	}
	if data["text"] != "2x + 3 = 7" || data["engine"] != "rapidocr+math" || data["model"] != "pix2text-mfr" ||
		data["confidence"] != 0.97 || data["minConfidence"] != 0.92 || data["inferenceMs"] != 38.5 {
		t.Fatalf("unexpected OCR DTO fields: %+v", data)
	}

	// 2. 非空 fileRef 返回 400 / 4000。
	rec, body = doJSON(t, h, http.MethodPost, "/api/analyze/photo/ocr", env.token, "", map[string]any{
		"imageBase64": imgB64,
		"mimeType":    "image/jpeg",
		"fileRef":     "oss://legacy/1.jpg",
	})
	if rec.Code != http.StatusBadRequest || int(body["code"].(float64)) != apperr.CodeInvalid {
		t.Fatalf("non-empty fileRef = (%d, %v), want 400/4000", rec.Code, body)
	}

	// 3. 原始二进制 image/png 同样支持。
	rawReq := httptest.NewRequest(http.MethodPost, "/api/analyze/photo/ocr", bytes.NewReader([]byte("png-bin")))
	rawReq.Header.Set("Authorization", "Bearer "+env.token)
	rawReq.Header.Set("Content-Type", "image/png")
	rawRec := httptest.NewRecorder()
	h.ServeHTTP(rawRec, rawReq)
	if rawRec.Code != http.StatusOK || !strings.Contains(rawRec.Body.String(), `"text":"2x + 3 = 7"`) {
		t.Fatalf("raw binary OCR = %d body=%s", rawRec.Code, rawRec.Body.String())
	}

	// 4. 超过 5 MB 返回非 200 拒绝。
	over := bytes.Repeat([]byte("a"), photo.MaxImageBytes+10)
	overReq := httptest.NewRequest(http.MethodPost, "/api/analyze/photo/ocr", bytes.NewReader(over))
	overReq.Header.Set("Authorization", "Bearer "+env.token)
	overReq.Header.Set("Content-Type", "image/jpeg")
	overRec := httptest.NewRecorder()
	h.ServeHTTP(overRec, overReq)
	if overRec.Code == http.StatusOK {
		t.Fatalf("oversized OCR unexpectedly succeeded: %s", overRec.Body.String())
	}
}

func TestPhotoSolveAndJudgeEmptyTagsJSONArray(t *testing.T) {
	env := newFullHTTPEnv(t, stubPinger{}, stubPinger{})
	solveJSON := `{"questionText":"3+4","answer":"7","analysis":"加法",` +
		`"knowledgeTags":[],"resultSource":"SERVER_AI"}`
	judgeJSON := `{"isCorrect":true,"score":100,"errorType":"NONE",` +
		`"explanation":"对","analysis":"好","knowledgeTags":[],"resultSource":"SERVER_AI"}`
	env.ai.SolveEvents = []ai.FeatureEvent{{Event: "final", ResultJSON: solveJSON}, {Event: "done"}}
	env.ai.JudgeEvents = []ai.FeatureEvent{{Event: "final", ResultJSON: judgeJSON}, {Event: "done"}}
	h := env.api.Router()

	rec, body := doJSON(t, h, http.MethodPost, "/api/analyze/photo/question", env.token, "idem-tag-1", map[string]any{
		"clientOcrText": "3+4",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("photo solve = %d body=%s", rec.Code, rec.Body.String())
	}
	s := rec.Body.String()
	if !strings.Contains(s, `"knowledgeTags":[]`) || strings.Contains(s, `"knowledgeTags":null`) {
		t.Fatalf("photo solve serialized nil knowledgeTags: %s", s)
	}
	sessID := body["data"].(map[string]any)["judgeSessionId"].(string)

	rec, _ = doJSON(t, h, http.MethodPost, "/api/analyze/photo/answer", env.token, "idem-tag-2", map[string]any{
		"judgeSessionId": sessID,
		"clientOcrText":  "7",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("photo judge = %d body=%s", rec.Code, rec.Body.String())
	}
	js := rec.Body.String()
	if !strings.Contains(js, `"knowledgeTags":[]`) || strings.Contains(js, `"knowledgeTags":null`) {
		t.Fatalf("photo judge serialized nil knowledgeTags: %s", js)
	}
}

func TestReadingAndReportSSESingleTerminalOnError(t *testing.T) {
	env := newFullHTTPEnv(t, stubPinger{}, stubPinger{})
	h := env.api.Router()

	assertSingleErr := func(t *testing.T, body, wantCode string) {
		t.Helper()
		if got := strings.Count(body, "event: error\n"); got != 1 {
			t.Fatalf("expected exactly 1 event: error, got %d; body=%s", got, body)
		}
		if strings.Contains(body, "event: final\n") || strings.Contains(body, "event: done\n") {
			t.Fatalf("illegal terminal event after error; body=%s", body)
		}
		if !strings.Contains(body, `"errorCode":"`+wantCode+`"`) || !strings.Contains(body, `"message":`) {
			t.Fatalf("malformed error payload; body=%s", body)
		}
	}

	t.Run("reading quick-ai/stream", func(t *testing.T) {
		env.ai.ReaderEvents = []ai.HarnessEvent{
			{Event: "delta", Delta: "部分"},
			{Event: "error", ErrorCode: "5020", ErrorMessage: "provider failed"},
		}
		qPath := "/api/reading/materials/" + env.materialID + "/quick-ai/stream"
		rec, _ := doJSON(t, h, http.MethodPost, qPath, env.token, "", map[string]any{
			"anchor": "sec_01", "selectedText": "极限的定义", "action": "EXPLAIN",
		})
		if rec.Code != http.StatusOK {
			t.Fatalf("status = %d", rec.Code)
		}
		assertSingleErr(t, rec.Body.String(), "5020")
	})

	t.Run("report interpret/stream never falls back after error", func(t *testing.T) {
		env.ai.ReportEvents = []ai.HarnessEvent{
			{Event: "error", ErrorCode: "5021", ErrorMessage: "timeout"},
		}
		rec, _ := doJSON(t, h, http.MethodPost, "/api/reports/weekly/interpret/stream", env.token, "", map[string]any{
			"weekStart": "2026-12-01",
		})
		if rec.Code != http.StatusOK {
			t.Fatalf("status = %d", rec.Code)
		}
		body := rec.Body.String()
		assertSingleErr(t, body, "5021")
		if strings.Contains(body, "event: start\n") || strings.Contains(body, "规则摘要") {
			t.Fatalf("emitRuleFallback illegally ran after harness error; body=%s", body)
		}
	})

	t.Run("ai feature-text/stream", func(t *testing.T) {
		env.ai.ReaderEvents = []ai.HarnessEvent{
			{Event: "error", ErrorCode: "4290", ErrorMessage: "rate limited"},
		}
		rec, _ := doJSON(t, h, http.MethodPost, "/api/ai/feature-text/stream", env.token, "", map[string]any{
			"scene": "learning_summary", "prompt": "总结", "context": "内容",
		})
		if rec.Code != http.StatusOK {
			t.Fatalf("status = %d", rec.Code)
		}
		assertSingleErr(t, rec.Body.String(), "4290")
	})
}

func TestSpaceCurrentPopulatesAndInvalidatesHotCache(t *testing.T) {
	env := newFullHTTPEnv(t, stubPinger{}, stubPinger{})
	h := env.api.Router()
	ctx := context.Background()

	_ = env.redis.DelUserSpace(ctx, env.userID)
	if _, hit, _ := env.redis.GetUserSpace(ctx, env.userID); hit {
		t.Fatal("expected cold user_space cache")
	}

	rec, body := doJSON(t, h, http.MethodGet, "/api/spaces/current", env.token, "", nil)
	if rec.Code != http.StatusOK {
		t.Fatalf("GET /api/spaces/current = %d body=%s", rec.Code, rec.Body.String())
	}
	data := body["data"].(map[string]any)
	if data["id"] != env.spaceID || data["isActive"] != true {
		t.Fatalf("unexpected current space DTO: %+v", data)
	}
	cached, hit, err := env.redis.GetUserSpace(ctx, env.userID)
	if err != nil || !hit || cached.SpacePublicID != env.spaceID {
		t.Fatalf("expected GET /api/spaces/current to populate cache: (%+v, hit=%v, err=%v)", cached, hit, err)
	}

	rec, _ = doJSON(t, h, http.MethodPut, "/api/spaces/"+env.spaceID, env.token, "idem-sp-upd", map[string]any{
		"name": "更新后空间",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("PUT /api/spaces = %d body=%s", rec.Code, rec.Body.String())
	}
	if _, hit, _ := env.redis.GetUserSpace(ctx, env.userID); hit {
		t.Fatal("expected PUT /api/spaces to invalidate Redis user_space cache")
	}

	rec, body = doJSON(t, h, http.MethodGet, "/api/spaces/current", env.token, "", nil)
	if rec.Code != http.StatusOK || body["data"].(map[string]any)["name"] != "更新后空间" {
		t.Fatalf("reloaded current space = (%d, %v)", rec.Code, body)
	}
}

type costLimitEnv struct {
	h       http.Handler
	clk     *cognorautil.FixedClock
	authSvc *auth.Service
	userID  string
	token   string
}

func newCostLimitEnv(t *testing.T) costLimitEnv {
	t.Helper()
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	rStore := redisfake.New(clk)
	aiSvc := seedFakeAI()
	aiSvc.OCRResp = ai.OCRResp{Engine: "rapidocr", Text: "x+1"}
	signer, err := security.NewAccessSigner([]byte(strings.Repeat("r", 32)), 15*time.Minute, clk)
	if err != nil {
		t.Fatal(err)
	}
	uRepo := userfake.New()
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
	wbSvc, err := wrongbook.NewService(wrongbook.Deps{
		Repo: wrongbookfake.New(), Spaces: spAdp, AI: aiSvc, Clock: clk,
	})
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
	repSvc, err := report.NewService(report.Deps{
		Repo: reportfake.New(), Spaces: spAdp, AI: aiSvc, Clock: clk,
	})
	if err != nil {
		t.Fatal(err)
	}
	readSvc, err := reading.NewService(reading.Deps{Repo: readingfake.New(clk), Spaces: spAdp, AI: aiSvc})
	if err != nil {
		t.Fatal(err)
	}
	sess, err := authSvc.Register(context.Background(), auth.RegisterInput{
		Username: "rl_user", Password: "password123", DeviceID: "dev-rl",
	})
	if err != nil {
		t.Fatal(err)
	}
	sp, err := spSvc.CreateAndActivate(context.Background(), sess.User.PublicID, space.CreateInput{
		Name: "限流测试空间", TemplateType: "考研",
	})
	if err != nil {
		t.Fatal(err)
	}
	recRepo.SetActiveSpace(sess.User.PublicID, sp.PublicID)
	api := httptransport.NewAPI(cognorautil.NewLogger(io.Discard, slog.LevelError), clk)
	api.MountBusinessRoutes(httptransport.RoutesDeps{
		Auth: authSvc, User: user.NewService(uRepo, clk), Space: spSvc, Plan: planSvc,
		Photo: photoSvc, Recite: reciteSvc, WrongBook: wbSvc, Recommend: recSvc,
		Report: repSvc, Reading: readSvc, Verifier: signer, Redis: rStore,
		AuthRateRPS: 20, GeneralRateRPS: 50,
		CostLimit: httptransport.CostRateLimit{
			MinuteWindow: time.Minute,
			DayWindow:    24 * time.Hour,
			AIPerMinute:  1,
			OCRPerMinute: 1,
			ASRPerMinute: 1,
			AIPerDay:     2,
		},
	})
	return costLimitEnv{
		h: api.Router(), clk: clk, authSvc: authSvc,
		userID: sess.User.PublicID, token: sess.AccessToken,
	}
}

func TestCostRateLimitsAIAndOCR(t *testing.T) {
	env := newCostLimitEnv(t)

	// 1. BucketOCR 分钟限流（1/min）。
	imgB64 := base64.StdEncoding.EncodeToString([]byte("jpg"))
	rec, _ := doJSON(t, env.h, http.MethodPost, "/api/analyze/photo/ocr", env.token, "", map[string]any{
		"imageBase64": imgB64, "mimeType": "image/jpeg",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("OCR #1 = %d body=%s", rec.Code, rec.Body.String())
	}
	rec, body := doJSON(t, env.h, http.MethodPost, "/api/analyze/photo/ocr", env.token, "", map[string]any{
		"imageBase64": imgB64, "mimeType": "image/jpeg",
	})
	if rec.Code != http.StatusTooManyRequests || int(body["code"].(float64)) != apperr.CodeRateLimited {
		t.Fatalf("OCR #2 = (%d, %v), want 429/4290", rec.Code, body)
	}

	// 2. BucketAI 分钟限流（1/min）与日限流（2/day）。
	payload := map[string]any{"knowledgeTags": []string{"高数"}, "count": 1, "source": "AI"}
	rec, _ = doJSON(t, env.h, http.MethodPost, "/api/recommendations/generate", env.token, "rl-ai-1", payload)
	if rec.Code != http.StatusOK {
		t.Fatalf("AI #1 = %d body=%s", rec.Code, rec.Body.String())
	}
	rec, body = doJSON(t, env.h, http.MethodPost, "/api/recommendations/generate", env.token, "rl-ai-2", payload)
	if rec.Code != http.StatusTooManyRequests || int(body["code"].(float64)) != apperr.CodeRateLimited {
		t.Fatalf("AI minute limit = (%d, %v), want 429/4290", rec.Code, body)
	}
	env.clk.Advance(61 * time.Second)
	rec, _ = doJSON(t, env.h, http.MethodPost, "/api/recommendations/generate", env.token, "rl-ai-3", payload)
	if rec.Code != http.StatusOK {
		t.Fatalf("AI after minute reset = %d body=%s", rec.Code, rec.Body.String())
	}
	env.clk.Advance(61 * time.Second)
	rec, body = doJSON(t, env.h, http.MethodPost, "/api/recommendations/generate", env.token, "rl-ai-4", payload)
	if rec.Code != http.StatusTooManyRequests || int(body["code"].(float64)) != apperr.CodeRateLimited {
		t.Fatalf("AI day limit = (%d, %v), want 429/4290", rec.Code, body)
	}
}

func TestCostRateLimitASRWSPreUpgrade(t *testing.T) {
	env := newCostLimitEnv(t)

	// 1. 同 IP 不同临时端口升级前即被 BucketASR 拦截返回 4290。
	wsReq1 := httptest.NewRequest(http.MethodGet, "/api/analyze/recite/stream?ticket=bad1", nil)
	wsReq1.RemoteAddr = "198.51.100.5:30001"
	wsRec1 := httptest.NewRecorder()
	env.h.ServeHTTP(wsRec1, wsReq1)
	if wsRec1.Code != http.StatusUnauthorized {
		t.Fatalf("WS #1 invalid ticket = %d, want 401", wsRec1.Code)
	}

	wsReq2 := httptest.NewRequest(http.MethodGet, "/api/analyze/recite/stream?ticket=bad2", nil)
	wsReq2.RemoteAddr = "198.51.100.5:30002"
	wsRec2 := httptest.NewRecorder()
	env.h.ServeHTTP(wsRec2, wsReq2)
	var wsBody map[string]any
	_ = json.Unmarshal(wsRec2.Body.Bytes(), &wsBody)
	if wsRec2.Code != http.StatusTooManyRequests || int(wsBody["code"].(float64)) != apperr.CodeRateLimited {
		t.Fatalf("WS #2 pre-upgrade ASR limit = (%d, %v), want 429/4290", wsRec2.Code, wsBody)
	}

	// 2. 跨 IP 持有效背诵会话票据按已认证用户 ID 触发 BucketASR 限流（1/min）。
	env.clk.Advance(61 * time.Second)
	_, artBody := doJSON(t, env.h, http.MethodPost, "/api/recite/articles", env.token, "rl-art-1", map[string]any{
		"title": "限流测试文章", "content": "天地玄黄",
	})
	artID := artBody["data"].(map[string]any)["publicId"].(string)
	_, c1Body := doJSON(t, env.h, http.MethodPost, "/api/recite/articles/"+artID+"/checks", env.token, "rl-chk-1", nil)
	s1 := c1Body["data"].(map[string]any)["sessionId"].(string)
	_, c2Body := doJSON(t, env.h, http.MethodPost, "/api/recite/articles/"+artID+"/checks", env.token, "rl-chk-2", nil)
	s2 := c2Body["data"].(map[string]any)["sessionId"].(string)

	t1, err := env.authSvc.IssueWSTicket(context.Background(), env.userID, auth.WSTicketInput{
		Purpose: "RECITE", ResourceID: s1,
	})
	if err != nil {
		t.Fatal(err)
	}
	t2, err := env.authSvc.IssueWSTicket(context.Background(), env.userID, auth.WSTicketInput{
		Purpose: "RECITE", ResourceID: s2,
	})
	if err != nil {
		t.Fatal(err)
	}
	uReq1 := httptest.NewRequest(http.MethodGet, "/api/analyze/recite/stream?ticket="+t1.Ticket+"&resourceId="+s1, nil)
	uReq1.RemoteAddr = "203.0.113.1:40001"
	uRec1 := httptest.NewRecorder()
	env.h.ServeHTTP(uRec1, uReq1)
	if uRec1.Code == http.StatusTooManyRequests || uRec1.Code == http.StatusUnauthorized {
		t.Fatalf("first valid user WS attempt = %d body=%s", uRec1.Code, uRec1.Body.String())
	}
	uReq2 := httptest.NewRequest(http.MethodGet, "/api/analyze/recite/stream?ticket="+t2.Ticket+"&resourceId="+s2, nil)
	uReq2.RemoteAddr = "203.0.113.2:40002"
	uRec2 := httptest.NewRecorder()
	env.h.ServeHTTP(uRec2, uReq2)
	if uRec2.Code != http.StatusTooManyRequests {
		t.Fatalf("second user WS attempt from new IP = %d body=%s, want 429", uRec2.Code, uRec2.Body.String())
	}
}
