package httptransport_test

import (
	"bytes"
	"context"
	"encoding/base64"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/gorilla/websocket"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/photo"
	"github.com/Kuaghara/cognora/business-api/internal/photo/photofake"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	httptransport "github.com/Kuaghara/cognora/business-api/internal/transport/http"
)

func TestPhotoHTTPStreamAnd4094Expiry(t *testing.T) {
	env := newFullHTTPEnv(t, stubPinger{}, stubPinger{})
	h := env.api.Router()

	// 1. 超过 5 MB 原始图片直接被拒返回 4000。
	bigReq := httptest.NewRequest(
		http.MethodPost, "/api/analyze/photo/question",
		bytes.NewReader(make([]byte, photo.MaxImageBytes+1)),
	)
	bigReq.Header.Set("Content-Type", "image/jpeg")
	bigReq.Header.Set("Authorization", "Bearer "+env.token)
	bigRec := httptest.NewRecorder()
	h.ServeHTTP(bigRec, bigReq)
	if bigRec.Code != http.StatusBadRequest {
		t.Fatalf("oversized photo status = %d, want 400", bigRec.Code)
	}

	// 2. 拍照解题 SSE 流：接受空 fileRef，仅发单次 meta，且返回 id: <seq>、final 与 done。
	rec, _ := doJSON(t, h, http.MethodPost, "/api/analyze/photo/question/stream", env.token, "", map[string]any{
		"fileRef":     "",
		"imageBase64": base64.StdEncoding.EncodeToString([]byte("fake-jpg")),
		"mimeType":    "image/jpeg",
	})
	if rec.Code != http.StatusOK ||
		strings.Count(rec.Body.String(), "event: meta") != 1 ||
		!strings.Contains(rec.Body.String(), "id: 1") ||
		!strings.Contains(rec.Body.String(), "event: final") ||
		!strings.Contains(rec.Body.String(), "event: done") {
		t.Fatalf("photo solve SSE = %d body=%s", rec.Code, rec.Body.String())
	}

	// 非空 fileRef 返回 400 / 4000。
	rec, body := doJSON(t, h, http.MethodPost, "/api/analyze/photo/question", env.token, "", map[string]any{
		"fileRef": "legacy-ref", "clientOcrText": "1+1",
	})
	if rec.Code != http.StatusBadRequest || int(body["code"].(float64)) != apperr.CodeInvalid {
		t.Fatalf("non-empty fileRef = (%d, %v), want 400/4000", rec.Code, body)
	}

	// 3. 非流式解题后推进时钟 31 分钟触发 409 / 4094。
	rec, body = doJSON(t, h, http.MethodPost, "/api/analyze/photo/question", env.token, "idem-p-1", map[string]any{
		"fileRef":       "",
		"clientOcrText": "求 2x+3=7",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("photo solve = %d body=%s", rec.Code, rec.Body.String())
	}
	data := body["data"].(map[string]any)
	sessID := data["judgeSessionId"].(string)

	env.clk.Advance(31 * time.Minute)
	// 推进 31 分钟后原 15m accessToken 已自然过期，重新登录获取新令牌再验证 4094 判题参考解过期。
	loginRec, loginBody := doJSON(t, h, http.MethodPost, "/api/auth/login", "", "", map[string]any{
		"username": "alice", "password": "password123", "deviceId": "dev-1",
	})
	if loginRec.Code != http.StatusOK {
		t.Fatalf("re-login = %d body=%s", loginRec.Code, loginRec.Body.String())
	}
	freshToken := loginBody["data"].(map[string]any)["accessToken"].(string)

	rec, body = doJSON(t, h, http.MethodPost, "/api/analyze/photo/answer", freshToken, "idem-p-2", map[string]any{
		"judgeSessionId": sessID,
		"clientOcrText":  "x=2",
	})
	if rec.Code != http.StatusConflict || int(body["code"].(float64)) != apperr.CodePhotoRefExpired {
		t.Fatalf("expired judge = (%d, %v), want 409/4094", rec.Code, body)
	}
}

func TestReciteWSOneTimeGETDELTicketAndSSEFlow(t *testing.T) {
	env := newFullHTTPEnv(t, stubPinger{}, stubPinger{})
	h := env.api.Router()

	// 1. 新建背诵文章并创建持久背诵检查会话。
	rec, body := doJSON(t, h, http.MethodPost, "/api/recite/articles", env.token, "idem-art-1", map[string]any{
		"title": "千字文", "content": "天地玄黄",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("create article = %d body=%s", rec.Code, rec.Body.String())
	}
	artID := body["data"].(map[string]any)["publicId"].(string)

	rec, body = doJSON(t, h, http.MethodPost, "/api/recite/articles/"+artID+"/checks", env.token, "idem-chk-1", nil)
	if rec.Code != http.StatusOK {
		t.Fatalf("start check = %d body=%s", rec.Code, rec.Body.String())
	}
	sessID := body["data"].(map[string]any)["sessionId"].(string)

	// 2. 签发 60s 一次性 WS 票据。
	rec, body = doJSON(t, h, http.MethodPost, "/api/auth/ws-ticket", env.token, "", map[string]any{
		"purpose": "RECITE", "resourceId": sessID,
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("ws-ticket = %d body=%s", rec.Code, rec.Body.String())
	}
	ticket := body["data"].(map[string]any)["ticket"].(string)

	// 3. 首次 WS 升级消费票据并流式发送音频帧。
	srv := httptest.NewServer(h)
	defer srv.Close()
	wsURL := "ws" + strings.TrimPrefix(srv.URL, "http") + "/api/analyze/recite/stream"
	hdr := http.Header{
		"Authorization":    []string{"Bearer " + ticket},
		"X-WS-Resource-ID": []string{sessID},
	}
	driveReciteWS(t, wsURL, hdr)

	// 4. 同一票据二次连接必须失败并返回 401（GETDEL 原子单次消费）。
	_, secondResp, err := websocket.DefaultDialer.Dial(wsURL, hdr)
	if err == nil {
		t.Fatal("second WS dial with reused ticket must fail")
	}
	if secondResp == nil || secondResp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("second WS status = %v, want 401", secondResp)
	}
	if secondResp.Body != nil {
		_ = secondResp.Body.Close()
	}

	// 5. SSE 结算流与确认入库。
	ssePath := "/api/analyze/recite/" + sessID + "/result/stream"
	rec, _ = doJSON(t, h, http.MethodPost, ssePath, env.token, "", nil)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "event: done") {
		t.Fatalf("recite result SSE = %d body=%s", rec.Code, rec.Body.String())
	}
	confirmPath := "/api/recite/checks/" + sessID + "/confirm"
	rec, _ = doJSON(t, h, http.MethodPost, confirmPath, env.token, "idem-conf-1", map[string]any{
		"idempotencyKey": "conf-key-1", "confirmed": true,
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("confirm recite check = %d body=%s", rec.Code, rec.Body.String())
	}
}

func driveReciteWS(t *testing.T, wsURL string, hdr http.Header) {
	t.Helper()
	conn, resp, err := websocket.DefaultDialer.Dial(wsURL, hdr)
	if err != nil {
		t.Fatalf("first WS dial failed: %v", err)
	}
	if resp != nil && resp.Body != nil {
		_ = resp.Body.Close()
	}
	defer func() { _ = conn.Close() }()

	var ready map[string]any
	if err := conn.ReadJSON(&ready); err != nil || ready["type"] != "ready" {
		t.Fatalf("expected ready frame, got (%v, %v)", ready, err)
	}
	if err := conn.WriteJSON(map[string]any{"type": "start", "mimeType": "audio/wav"}); err != nil {
		t.Fatal(err)
	}
	if err := conn.WriteJSON(map[string]any{
		"type": "audio", "data": base64.StdEncoding.EncodeToString([]byte("pcm-bytes")),
	}); err != nil {
		t.Fatal(err)
	}
	if err := conn.WriteJSON(map[string]any{"type": "finish"}); err != nil {
		t.Fatal(err)
	}
	for range 4 {
		var msg map[string]any
		if err := conn.ReadJSON(&msg); err != nil {
			t.Fatalf("read ws msg err = %v", err)
		}
		if msg["type"] == "finished" {
			return
		}
	}
	t.Fatal("expected finished ws frame")
}

func TestReciteWSEarlyErrorNoDeadlockAndDuplicateStartNoRace(t *testing.T) {
	env := newFullHTTPEnv(t, stubPinger{}, stubPinger{})
	h := env.api.Router()

	_, artBody := doJSON(t, h, http.MethodPost, "/api/recite/articles", env.token, "idem-art-2", map[string]any{
		"title": "过长音频测试", "content": "天地玄黄",
	})
	artID := artBody["data"].(map[string]any)["publicId"].(string)
	_, chkBody := doJSON(t, h, http.MethodPost, "/api/recite/articles/"+artID+"/checks", env.token, "idem-chk-2", nil)
	sessID := chkBody["data"].(map[string]any)["sessionId"].(string)
	_, tokBody := doJSON(t, h, http.MethodPost, "/api/auth/ws-ticket", env.token, "", map[string]any{
		"purpose": "RECITE", "resourceId": sessID,
	})
	ticket := tokBody["data"].(map[string]any)["ticket"].(string)

	srv := httptest.NewServer(h)
	defer srv.Close()
	wsURL := "ws" + strings.TrimPrefix(srv.URL, "http") + "/api/analyze/recite/stream"
	hdr := http.Header{
		"Authorization":    []string{"Bearer " + ticket},
		"X-WS-Resource-ID": []string{sessID},
	}
	conn, resp, err := websocket.DefaultDialer.Dial(wsURL, hdr)
	if err != nil {
		t.Fatalf("WS dial err = %v", err)
	}
	if resp != nil && resp.Body != nil {
		_ = resp.Body.Close()
	}
	defer func() { _ = conn.Close() }()

	var ready map[string]any
	if err := conn.ReadJSON(&ready); err != nil || ready["type"] != "ready" {
		t.Fatalf("expected ready, got (%v, %v)", ready, err)
	}
	// 全双工并发读，避免客户端持续塞满服务端接收缓冲导致 TCP RST 丢弃 error 帧。
	errFrameCh := make(chan map[string]any, 1)
	go func() {
		_ = conn.SetReadDeadline(time.Now().Add(3 * time.Second))
		for range 10 {
			var msg map[string]any
			if err := conn.ReadJSON(&msg); err != nil {
				return
			}
			if msg["type"] == "error" {
				errFrameCh <- msg
				return
			}
		}
	}()

	// 发送重复 start + 40 个 300KB 二进制分片（超 10MB 与 32 缓冲上限），验证无竞态、无死锁并及时返回 error 帧。
	_ = conn.WriteJSON(map[string]any{"type": "start", "mimeType": "audio/wav", "language": "zh"})
	_ = conn.WriteJSON(map[string]any{"type": "start", "mimeType": "audio/ogg", "language": "en"})
	chunk := make([]byte, 300<<10)
	for range 40 {
		select {
		case <-errFrameCh:
			return
		default:
		}
		if err := conn.WriteMessage(websocket.BinaryMessage, chunk); err != nil {
			break
		}
	}
	select {
	case <-errFrameCh:
		return
	case <-time.After(3 * time.Second):
		t.Fatal("did not receive error frame on oversized WS stream")
	}
}

type slowPhotoAI struct{}

func (slowPhotoAI) RecognizeOCR(context.Context, ai.OCRReq) (ai.OCRResp, error) {
	return ai.OCRResp{Engine: "rapidocr", Text: "1+1"}, nil
}

func (slowPhotoAI) PhotoSolve(
	ctx context.Context,
	_ ai.PhotoSolveReq,
	onEvent func(ai.FeatureEvent) error,
) error {
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-time.After(60 * time.Millisecond):
	}
	solveJSON := `{"questionText":"1+1","answer":"2","analysis":"1+1=2","knowledgeTags":["基础"],"resultSource":"SERVER_AI"}`
	_ = onEvent(ai.FeatureEvent{Event: "final", ResultJSON: solveJSON})
	return onEvent(ai.FeatureEvent{Event: "done"})
}

func (slowPhotoAI) PhotoJudge(context.Context, ai.PhotoJudgeReq, func(ai.FeatureEvent) error) error {
	return nil
}

func TestSSEHeartbeatEmittedDuringSlowStream(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	repo := photofake.New()
	repo.SetActiveSpace("usr-hb", "sp-hb")
	photoSvc, err := photo.NewService(photo.Deps{
		Repo: repo, Spaces: repo, Refs: redisfake.New(clk), AI: slowPhotoAI{}, Clock: clk,
	})
	if err != nil {
		t.Fatal(err)
	}
	signer, err := security.NewAccessSigner([]byte(strings.Repeat("h", 32)), 15*time.Minute, clk)
	if err != nil {
		t.Fatal(err)
	}
	tok, err := signer.SignAccess("usr-hb")
	if err != nil {
		t.Fatal(err)
	}
	logger := slog.New(slog.NewTextHandler(io.Discard, nil))
	api := httptransport.NewAPI(logger, clk)
	api.MountBusinessRoutes(httptransport.RoutesDeps{
		Photo:                photoSvc,
		Verifier:             signer,
		SSEHeartbeatInterval: 15 * time.Millisecond,
		Logger:               logger,
	})
	rec, _ := doJSON(t, api.Router(), http.MethodPost, "/api/analyze/photo/question/stream", tok, "", map[string]any{
		"clientOcrText": "1+1",
	})
	if rec.Code != http.StatusOK ||
		!strings.Contains(rec.Body.String(), "event: heartbeat") ||
		!strings.Contains(rec.Body.String(), "event: done") {
		t.Fatalf("expected heartbeat + done in SSE stream, got (%d) %s", rec.Code, rec.Body.String())
	}
}
