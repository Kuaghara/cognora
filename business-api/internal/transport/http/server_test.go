package httptransport

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"

	servicehealth "github.com/Kuaghara/complection/business-api/internal/health"
	"github.com/Kuaghara/complection/business-api/internal/util"
)

func TestHealthzIsAlwaysLive(t *testing.T) {
	readiness := servicehealth.NewState()
	response := request(t, NewHandler(readiness), http.MethodGet, "/healthz", "")

	if response.Code != http.StatusOK {
		t.Fatalf("status = %d, want %d", response.Code, http.StatusOK)
	}
	assertHealthResponse(t, response.Body.Bytes(), "ok")
}

func TestReadyzReflectsReadiness(t *testing.T) {
	readiness := servicehealth.NewState()
	handler := NewHandler(readiness)

	notReady := request(t, handler, http.MethodGet, "/readyz", "")
	if notReady.Code != http.StatusServiceUnavailable {
		t.Fatalf("not-ready status = %d, want %d", notReady.Code, http.StatusServiceUnavailable)
	}
	assertHealthResponse(t, notReady.Body.Bytes(), "not_ready")

	readiness.SetReady(true)
	ready := request(t, handler, http.MethodGet, "/readyz", "")
	if ready.Code != http.StatusOK {
		t.Fatalf("ready status = %d, want %d", ready.Code, http.StatusOK)
	}
	assertHealthResponse(t, ready.Body.Bytes(), "ready")
}

func TestRequestIDIsPreservedOrGenerated(t *testing.T) {
	handler := NewHandler(servicehealth.NewState())

	preserved := request(t, handler, http.MethodGet, "/healthz", "trace-123")
	if got := preserved.Header().Get(util.RequestIDHeader); got != "trace-123" {
		t.Fatalf("request ID = %q, want trace-123", got)
	}

	generated := request(t, handler, http.MethodGet, "/healthz", "bad value")
	if got := generated.Header().Get(util.RequestIDHeader); got == "" || got == "bad value" {
		t.Fatalf("generated request ID = %q", got)
	}
}

func TestHealthRejectsOtherMethods(t *testing.T) {
	response := request(t, NewHandler(servicehealth.NewState()), http.MethodPost, "/healthz", "")
	if response.Code != http.StatusMethodNotAllowed {
		t.Fatalf("status = %d, want %d", response.Code, http.StatusMethodNotAllowed)
	}
}

func request(t *testing.T, handler http.Handler, method, path, requestID string) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(method, path, nil)
	if requestID != "" {
		req.Header.Set(util.RequestIDHeader, requestID)
	}
	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, req)
	return recorder
}

func assertHealthResponse(t *testing.T, body []byte, wantStatus string) {
	t.Helper()
	var payload healthResponse
	if err := json.Unmarshal(body, &payload); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if payload.Status != wantStatus {
		t.Fatalf("status payload = %q, want %q", payload.Status, wantStatus)
	}
	if payload.RequestID == "" {
		t.Fatal("requestId is empty")
	}
}
