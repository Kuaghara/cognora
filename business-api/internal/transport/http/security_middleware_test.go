package httptransport

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/observability"
	"github.com/Kuaghara/complection/business-api/internal/util"
)

type middlewareTestClock struct {
	now time.Time
}

func (c middlewareTestClock) Now() time.Time {
	return c.now
}

func TestSecurityMiddlewareCapturesStatusAndWritesSanitizedAudit(t *testing.T) {
	var events []observability.AuditEvent
	middleware, err := NewSecurityMiddleware(SecurityMiddlewareOptions{
		Clock: middlewareTestClock{now: time.Date(2026, time.November, 21, 10, 0, 0, 0, time.UTC)},
		AuditWriter: observability.AuditWriterFunc(func(_ context.Context, event observability.AuditEvent) error {
			events = append(events, event)
			return nil
		}),
		MetadataResolver: func(_ *http.Request) AuditMetadata {
			return AuditMetadata{
				UserPublicID: "usr_123",
				SpaceID:      "spc_123",
				Tool:         "plan_update",
				Action:       "preview",
			}
		},
	})
	if err != nil {
		t.Fatalf("NewSecurityMiddleware() error = %v", err)
	}

	handler := middleware.Wrap(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if got := r.URL.Query().Get("token"); got != "query-secret" {
			t.Fatalf("query token = %q", got)
		}
		if got := r.Header.Get("Authorization"); got != "Bearer header-secret" {
			t.Fatalf("authorization = %q", got)
		}
		w.WriteHeader(http.StatusCreated)
		_, _ = w.Write([]byte("body-secret"))
	}))
	wrapped := requestIDMiddleware(handler)

	request := httptest.NewRequest(
		http.MethodPost,
		"/api/spaces/spc_123?token=query-secret",
		strings.NewReader("body-secret"),
	)
	request.Header.Set(util.RequestIDHeader, "req-audit-123")
	request.Header.Set("Authorization", "Bearer header-secret")
	request.Header.Set("Cookie", "session=header-secret")
	response := httptest.NewRecorder()
	wrapped.ServeHTTP(response, request)

	if response.Code != http.StatusCreated {
		t.Fatalf("status = %d, want %d", response.Code, http.StatusCreated)
	}
	if len(events) != 1 {
		t.Fatalf("audit events = %d, want 1", len(events))
	}

	event := events[0]
	if event.RequestID != "req-audit-123" {
		t.Fatalf("request ID = %q", event.RequestID)
	}
	if event.UserPublicID != "usr_123" || event.SpaceID != "spc_123" {
		t.Fatalf("audit metadata = %+v", event)
	}
	if event.Method != http.MethodPost || event.Path != "/api/spaces/spc_123" {
		t.Fatalf("request fields = %s %s", event.Method, event.Path)
	}
	if event.Status != http.StatusCreated || event.Result != "success" {
		t.Fatalf("status/result = %d/%q", event.Status, event.Result)
	}
	if event.Tool != "plan_update" || event.Action != "preview" {
		t.Fatalf("tool/action = %q/%q", event.Tool, event.Action)
	}
	if event.Timestamp.IsZero() {
		t.Fatal("audit timestamp is zero")
	}

	encoded, err := json.Marshal(event)
	if err != nil {
		t.Fatalf("marshal audit event: %v", err)
	}
	for _, secret := range []string{"query-secret", "header-secret", "body-secret"} {
		if strings.Contains(string(encoded), secret) {
			t.Fatalf("audit event contains sensitive value %q: %s", secret, encoded)
		}
	}
}

func TestSecurityMiddlewareRateLimitUsesPrincipalAndReturns4290(t *testing.T) {
	var events []observability.AuditEvent
	var handlerCalls atomic.Int64
	middleware, err := NewSecurityMiddleware(SecurityMiddlewareOptions{
		Clock:        middlewareTestClock{now: time.Date(2026, time.November, 21, 10, 0, 0, 0, time.UTC)},
		RateLimitRPS: 1,
		AuditWriter: observability.AuditWriterFunc(func(_ context.Context, event observability.AuditEvent) error {
			events = append(events, event)
			return nil
		}),
	})
	if err != nil {
		t.Fatalf("NewSecurityMiddleware() error = %v", err)
	}

	handler := requestIDMiddleware(middleware.Wrap(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		handlerCalls.Add(1)
		w.WriteHeader(http.StatusNoContent)
	})))

	firstRequest := httptest.NewRequest(http.MethodGet, "/api/spaces", nil)
	firstRequest = firstRequest.WithContext(context.WithValue(
		firstRequest.Context(),
		apiPrincipalContextKey{},
		apiPrincipal{UserPublicID: "usr_rate_limited"},
	))
	first := httptest.NewRecorder()
	handler.ServeHTTP(first, firstRequest)
	if first.Code != http.StatusNoContent {
		t.Fatalf("first status = %d, want %d", first.Code, http.StatusNoContent)
	}

	secondRequest := httptest.NewRequest(http.MethodGet, "/api/spaces", nil)
	secondRequest = secondRequest.WithContext(context.WithValue(
		secondRequest.Context(),
		apiPrincipalContextKey{},
		apiPrincipal{UserPublicID: "usr_rate_limited"},
	))
	second := httptest.NewRecorder()
	handler.ServeHTTP(second, secondRequest)
	if second.Code != http.StatusTooManyRequests {
		t.Fatalf("second status = %d, want %d", second.Code, http.StatusTooManyRequests)
	}
	if got := second.Header().Get("Retry-After"); got != "1" {
		t.Fatalf("Retry-After = %q, want 1", got)
	}

	var envelope apiEnvelope
	if err := json.Unmarshal(second.Body.Bytes(), &envelope); err != nil {
		t.Fatalf("decode rate-limit envelope: %v", err)
	}
	if envelope.Code != apiCodeRateLimited {
		t.Fatalf("error code = %d, want %d", envelope.Code, apiCodeRateLimited)
	}
	if envelope.RequestID == "" {
		t.Fatal("rate-limit response requestId is empty")
	}
	if got := handlerCalls.Load(); got != 1 {
		t.Fatalf("handler calls = %d, want 1", got)
	}
	if len(events) != 2 {
		t.Fatalf("audit events = %d, want 2", len(events))
	}
	if events[1].Status != http.StatusTooManyRequests || events[1].Result != "rate_limited" {
		t.Fatalf("rate-limit audit = %+v", events[1])
	}
}

func TestSecurityMiddlewareAppliesInjectedRequestTimeout(t *testing.T) {
	var event observability.AuditEvent
	var auditContextErr error
	middleware, err := NewSecurityMiddleware(SecurityMiddlewareOptions{
		Clock:          middlewareTestClock{now: time.Date(2026, time.November, 21, 10, 0, 0, 0, time.UTC)},
		RequestTimeout: 10 * time.Millisecond,
		AuditWriter: observability.AuditWriterFunc(func(ctx context.Context, recorded observability.AuditEvent) error {
			event = recorded
			auditContextErr = ctx.Err()
			return nil
		}),
		MetadataResolver: func(_ *http.Request) AuditMetadata {
			return AuditMetadata{UserPublicID: "usr_timeout"}
		},
	})
	if err != nil {
		t.Fatalf("NewSecurityMiddleware() error = %v", err)
	}

	handler := middleware.Wrap(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		<-r.Context().Done()
		w.WriteHeader(http.StatusGatewayTimeout)
	}))
	request := httptest.NewRequest(http.MethodGet, "/api/spaces", nil)
	response := httptest.NewRecorder()
	handler.ServeHTTP(response, request)

	if response.Code != http.StatusGatewayTimeout {
		t.Fatalf("status = %d, want %d", response.Code, http.StatusGatewayTimeout)
	}
	if event.Status != http.StatusGatewayTimeout || event.Result != "server_error" {
		t.Fatalf("timeout audit = %+v", event)
	}
	if auditContextErr != nil {
		t.Fatalf("audit context was cancelled: %v", auditContextErr)
	}
}
func TestSecurityMiddlewareOptionalPrincipalBypassesAuthenticatedLimiter(t *testing.T) {
	middleware, err := NewSecurityMiddleware(SecurityMiddlewareOptions{
		Clock:        middlewareTestClock{now: time.Unix(1_700_000_000, 0)},
		RateLimitRPS: 1,
	})
	if err != nil {
		t.Fatalf("NewSecurityMiddleware() error = %v", err)
	}

	handler := middleware.Wrap(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))
	for index := 0; index < 3; index++ {
		response := httptest.NewRecorder()
		handler.ServeHTTP(response, httptest.NewRequest(http.MethodGet, "/api/auth/login", nil))
		if response.Code != http.StatusNoContent {
			t.Fatalf("request %d status = %d, want %d", index, response.Code, http.StatusNoContent)
		}
	}
}

func TestSecurityMiddlewareRejectsNegativeConfiguration(t *testing.T) {
	if _, err := NewSecurityMiddleware(SecurityMiddlewareOptions{RateLimitRPS: -1}); err == nil {
		t.Fatal("negative rate limit was accepted")
	}
	if _, err := NewSecurityMiddleware(SecurityMiddlewareOptions{RequestTimeout: -time.Second}); err == nil {
		t.Fatal("negative request timeout was accepted")
	}
	if _, err := NewSecurityMiddleware(SecurityMiddlewareOptions{AITimeout: -time.Second}); err == nil {
		t.Fatal("negative AI timeout was accepted")
	}
}

func TestSecurityMiddlewareUsesAITimeoutForSyncAIEndpoints(t *testing.T) {
	middleware, err := NewSecurityMiddleware(SecurityMiddlewareOptions{
		Clock:          middlewareTestClock{now: time.Date(2026, time.November, 21, 10, 0, 0, 0, time.UTC)},
		RequestTimeout: 10 * time.Millisecond,
		AITimeout:      250 * time.Millisecond,
	})
	if err != nil {
		t.Fatalf("NewSecurityMiddleware() error = %v", err)
	}

	handler := middleware.Wrap(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		select {
		case <-time.After(40 * time.Millisecond):
			w.WriteHeader(http.StatusOK)
		case <-r.Context().Done():
			w.WriteHeader(http.StatusGatewayTimeout)
		}
	}))

	for _, path := range []string{
		"/api/analyze/photo/ocr",
		"/api/analyze/photo/question",
		"/api/analyze/photo/answer",
		"/api/recommendations/generate",
		"/api/wrongbook/cleanup",
	} {
		response := httptest.NewRecorder()
		handler.ServeHTTP(response, httptest.NewRequest(http.MethodPost, path, nil))
		if response.Code != http.StatusOK {
			t.Fatalf("%s status = %d, want 200 (AI timeout should not be clipped by RequestTimeout)", path, response.Code)
		}
	}
}
