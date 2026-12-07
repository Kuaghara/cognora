package httptransport

import (
	"bytes"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/go-chi/chi/v5"
	"github.com/gorilla/websocket"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/config"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
	"github.com/Kuaghara/cognora/business-api/internal/security"
)

type sampleReq struct {
	Title string `json:"title"`
}

func (s sampleReq) Validate() error {
	if strings.TrimSpace(s.Title) == "" {
		return errors.New("title is required")
	}
	return nil
}

func TestNewServerTimeoutsNoWriteTimeout(t *testing.T) {
	srv := NewServer("127.0.0.1:8080", config.HTTPConfig{
		ReadHeaderTimeout: config.Duration(5 * time.Second),
		IdleTimeout:       config.Duration(60 * time.Second),
	}, chi.NewRouter())
	if srv.ReadHeaderTimeout != 5*time.Second || srv.IdleTimeout != 60*time.Second {
		t.Fatalf("unexpected timeouts: readHeader=%v idle=%v", srv.ReadHeaderTimeout, srv.IdleTimeout)
	}
	if srv.WriteTimeout != 0 {
		t.Fatalf("WriteTimeout = %v, must be 0 to protect SSE streams", srv.WriteTimeout)
	}
}

func TestBindValidationAndErrorRedaction(t *testing.T) {
	logger := cognorautil.NewLogger(io.Discard, slog.LevelError)
	api := NewAPI(logger, nil)
	api.Router().Post("/items", api.Handle(func(c *Context) error {
		var req sampleReq
		if err := c.Bind(&req); err != nil {
			return err
		}
		if req.Title == "boom" {
			return errors.New("sql: secret password leaked")
		}
		return c.OK(map[string]string{"title": req.Title})
	}))

	tests := []struct {
		name       string
		body       string
		wantStatus int
		wantCode   int
	}{
		{name: "valid", body: `{"title":"math"}`, wantStatus: 200, wantCode: 0},
		{name: "unknown field", body: `{"title":"math","extra":1}`, wantStatus: 400, wantCode: apperr.CodeInvalid},
		{name: "validator fail", body: `{"title":"  "}`, wantStatus: 400, wantCode: apperr.CodeInvalid},
		{
			name:       "oversized json",
			body:       `{"title":"` + strings.Repeat("a", 1<<20) + `"}`,
			wantStatus: 400,
			wantCode:   apperr.CodeInvalid,
		},
		{name: "internal redacted", body: `{"title":"boom"}`, wantStatus: 500, wantCode: apperr.CodeInternal},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			req := httptest.NewRequest(http.MethodPost, "/items", strings.NewReader(tc.body))
			rec := httptest.NewRecorder()
			api.Router().ServeHTTP(rec, req)
			if rec.Code != tc.wantStatus {
				t.Fatalf("status = %d, want %d; body=%s", rec.Code, tc.wantStatus, rec.Body.String())
			}
			var env Envelope
			if err := json.Unmarshal(rec.Body.Bytes(), &env); err != nil {
				t.Fatalf("decode envelope: %v", err)
			}
			if env.Code != tc.wantCode {
				t.Fatalf("code = %d, want %d", env.Code, tc.wantCode)
			}
			if strings.Contains(rec.Body.String(), "secret password") {
				t.Fatalf("internal error message leaked to client")
			}
		})
	}
}

func TestAuthDedupAndRateLimitMiddlewares(t *testing.T) {
	signer, err := security.NewAccessSigner([]byte("0123456789abcdef0123456789abcdef"), time.Hour, nil)
	if err != nil {
		t.Fatal(err)
	}
	token, err := signer.SignAccess("usr-1")
	if err != nil {
		t.Fatal(err)
	}
	store := redisfake.New(nil)
	logger := cognorautil.NewLogger(io.Discard, slog.LevelError)
	api := NewAPI(logger, nil)

	failNext := false
	api.Router().Group(func(r chi.Router) {
		r.Use(AuthMiddleware(signer))
		r.Use(RateLimitMiddleware(RateLimitRule{
			Store:   store,
			Bucket:  redis.BucketAI,
			WinName: "m",
			Limit:   3,
			Window:  time.Minute,
			Logger:  logger,
		}))
		r.With(DedupMiddleware(store, logger)).Post("/writes", api.Handle(func(c *Context) error {
			if failNext {
				return apperr.Invalid("bad input")
			}
			return c.OK(map[string]string{"uid": c.UserID()})
		}))
	})

	// Missing auth -> 4010.
	rec := httptest.NewRecorder()
	api.Router().ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/writes", nil))
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("missing auth status = %d, want 401", rec.Code)
	}

	// Failed write releases dedup key -> immediate retry succeeds -> duplicate returns 4092.
	failNext = true
	req1 := httptest.NewRequest(http.MethodPost, "/writes", nil)
	req1.Header.Set("Authorization", "Bearer "+token)
	req1.Header.Set("Idempotency-Key", "k1")
	rec = httptest.NewRecorder()
	api.Router().ServeHTTP(rec, req1)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("failing write status = %d, want 400", rec.Code)
	}

	failNext = false
	req2 := httptest.NewRequest(http.MethodPost, "/writes", nil)
	req2.Header.Set("Authorization", "Bearer "+token)
	req2.Header.Set("Idempotency-Key", "k1")
	rec = httptest.NewRecorder()
	api.Router().ServeHTTP(rec, req2)
	if rec.Code != http.StatusOK {
		t.Fatalf("retry after failure status = %d, want 200", rec.Code)
	}

	req3 := httptest.NewRequest(http.MethodPost, "/writes", nil)
	req3.Header.Set("Authorization", "Bearer "+token)
	req3.Header.Set("Idempotency-Key", "k1")
	rec = httptest.NewRecorder()
	api.Router().ServeHTTP(rec, req3)
	if rec.Code != http.StatusConflict {
		t.Fatalf("duplicate status = %d, want 409", rec.Code)
	}

	// 4th request hits rate limit (limit=3) -> 4290.
	req4 := httptest.NewRequest(http.MethodPost, "/writes", nil)
	req4.Header.Set("Authorization", "Bearer "+token)
	rec = httptest.NewRecorder()
	api.Router().ServeHTTP(rec, req4)
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("rate limit status = %d, want 429", rec.Code)
	}
}

func TestSSEWriterAndWSUpgrade(t *testing.T) {
	rec := httptest.NewRecorder()
	sse := NewSSEWriter(rec, "req-sse", 5*time.Second)
	if err := sse.WriteEvent(1, "delta", map[string]string{"delta": "a\nb"}); err != nil {
		t.Fatalf("WriteEvent() error = %v", err)
	}
	if err := sse.WriteHeartbeat(2); err != nil {
		t.Fatalf("WriteHeartbeat() error = %v", err)
	}
	body := rec.Body.String()
	if !strings.Contains(body, "id: 1\nevent: delta\ndata: ") || !strings.Contains(body, "event: heartbeat") {
		t.Fatalf("unexpected SSE frames: %q", body)
	}

	// Live WebSocket upgrade routed through api.Router() (AccessLogMiddleware + statusRecorder).
	logger := cognorautil.NewLogger(io.Discard, slog.LevelError)
	api := NewAPI(logger, nil)
	api.Router().Get("/ws", func(w http.ResponseWriter, r *http.Request) {
		conn, err := UpgradeWS(w, r, DefaultWSConfig(config.HeartbeatConfig{}))
		if err != nil {
			return
		}
		defer func() { _ = conn.Close() }()
		mt, msg, err := conn.ReadMessage()
		if err != nil {
			return
		}
		_ = conn.WriteMessage(mt, msg)
	})
	ts := httptest.NewServer(api.Router())
	defer ts.Close()

	wsURL := "ws" + strings.TrimPrefix(ts.URL, "http") + "/ws"
	conn, resp, err := websocket.DefaultDialer.Dial(wsURL, nil)
	if err != nil {
		t.Fatalf("Dial WS error = %v", err)
	}
	defer func() {
		_ = resp.Body.Close()
		_ = conn.Close()
	}()
	if err := conn.WriteMessage(websocket.TextMessage, []byte("ping-audio")); err != nil {
		t.Fatal(err)
	}
	_, got, err := conn.ReadMessage()
	if err != nil || !bytes.Equal(got, []byte("ping-audio")) {
		t.Fatalf("WS echo = (%q, %v), want ping-audio", string(got), err)
	}
}

func TestDedupReleasesKeyOnHandlerPanic(t *testing.T) {
	store := redisfake.New(nil)
	logger := cognorautil.NewLogger(io.Discard, slog.LevelError)
	api := NewAPI(logger, nil)

	shouldPanic := true
	api.Router().With(DedupMiddleware(store, logger)).Post("/panic-write", api.Handle(func(c *Context) error {
		if shouldPanic {
			panic("unexpected crash")
		}
		return c.OK(map[string]bool{"recovered": true})
	}))

	req1 := httptest.NewRequest(http.MethodPost, "/panic-write", nil)
	req1.Header.Set("Idempotency-Key", "panic-k1")
	rec := httptest.NewRecorder()
	api.Router().ServeHTTP(rec, req1)
	if rec.Code != http.StatusInternalServerError {
		t.Fatalf("panic status = %d, want 500", rec.Code)
	}

	shouldPanic = false
	req2 := httptest.NewRequest(http.MethodPost, "/panic-write", nil)
	req2.Header.Set("Idempotency-Key", "panic-k1")
	rec = httptest.NewRecorder()
	api.Router().ServeHTTP(rec, req2)
	if rec.Code != http.StatusOK {
		t.Fatalf("retry after panic status = %d, want 200 (dedup key leaked?)", rec.Code)
	}
}

func TestRateLimitStripsEphemeralPortForUnauthenticated(t *testing.T) {
	store := redisfake.New(nil)
	logger := cognorautil.NewLogger(io.Discard, slog.LevelError)
	api := NewAPI(logger, nil)
	rl := RateLimitMiddleware(RateLimitRule{
		Store:   store,
		Bucket:  redis.BucketAI,
		WinName: "auth_sec",
		Limit:   2,
		Window:  time.Second,
		Logger:  logger,
	})
	api.Router().With(rl).Post("/pub", api.Handle(func(c *Context) error {
		return c.OK(map[string]bool{"ok": true})
	}))

	// 同一 IPv4 地址使用不同临时端口连续请求，第 3 次必须触发 4290 限流。
	for i, remote := range []string{"192.0.2.10:40001", "192.0.2.10:40002", "192.0.2.10:40003"} {
		req := httptest.NewRequest(http.MethodPost, "/pub", nil)
		req.RemoteAddr = remote
		rec := httptest.NewRecorder()
		api.Router().ServeHTTP(rec, req)
		want := http.StatusOK
		if i == 2 {
			want = http.StatusTooManyRequests
		}
		if rec.Code != want {
			t.Fatalf("req %d (%s) status = %d, want %d", i+1, remote, rec.Code, want)
		}
	}

	// IPv6 同样按纯 IP 限流，不因临时端口变化绕过。
	for i, remote := range []string{"[2001:db8::1]:50001", "[2001:db8::1]:50002", "[2001:db8::1]:50003"} {
		req := httptest.NewRequest(http.MethodPost, "/pub", nil)
		req.RemoteAddr = remote
		rec := httptest.NewRecorder()
		api.Router().ServeHTTP(rec, req)
		want := http.StatusOK
		if i == 2 {
			want = http.StatusTooManyRequests
		}
		if rec.Code != want {
			t.Fatalf("ipv6 req %d (%s) status = %d, want %d", i+1, remote, rec.Code, want)
		}
	}
}
