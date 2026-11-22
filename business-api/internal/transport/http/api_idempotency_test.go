package httptransport

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/idempotency"
)

type fakeIdempotencyService struct {
	claim        idempotency.ClaimResult
	claimErr     error
	complete     idempotency.Snapshot
	completeErr  error
	completeCall int
	releaseCall  int
}

func (f *fakeIdempotencyService) Claim(
	context.Context,
	string,
	string,
	string,
	string,
	string,
	time.Duration,
) (idempotency.ClaimResult, error) {
	return f.claim, f.claimErr
}

func (f *fakeIdempotencyService) Complete(
	_ context.Context,
	_,
	_,
	_ string,
	snapshot idempotency.Snapshot,
) error {
	f.completeCall++
	f.complete = snapshot
	return f.completeErr
}

func (f *fakeIdempotencyService) Release(context.Context, string, string, string) error {
	f.releaseCall++
	return nil
}

func TestIdempotencyCapturesAndReplaysSuccessfulMutation(t *testing.T) {
	service := &fakeIdempotencyService{claim: idempotency.ClaimResult{Acquired: true}}
	api := &API{idempotency: service}
	handlerCalls := 0
	handler := api.idempotent(func(w http.ResponseWriter, _ *http.Request) {
		handlerCalls++
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusCreated)
		_, _ = w.Write([]byte(`{"code":0}`))
	})
	request := idempotentTestRequest()
	recorder := httptest.NewRecorder()

	handler.ServeHTTP(recorder, request)

	if recorder.Code != http.StatusCreated || recorder.Body.String() != `{"code":0}` {
		t.Fatalf("response = %d %s", recorder.Code, recorder.Body.String())
	}
	if handlerCalls != 1 || service.completeCall != 1 {
		t.Fatalf("handler calls=%d complete calls=%d", handlerCalls, service.completeCall)
	}
	if service.complete.Status != http.StatusCreated ||
		service.complete.Headers["Content-Type"] != "application/json" ||
		string(service.complete.Body) != `{"code":0}` {
		t.Fatalf("snapshot = %+v", service.complete)
	}
}

func TestIdempotencyRejectsMissingKey(t *testing.T) {
	service := &fakeIdempotencyService{claim: idempotency.ClaimResult{Acquired: true}}
	api := &API{idempotency: service}
	handlerCalls := 0
	handler := api.idempotent(func(http.ResponseWriter, *http.Request) {
		handlerCalls++
	})
	request := httptest.NewRequest(http.MethodPost, "/api/test", nil)
	recorder := httptest.NewRecorder()

	handler.ServeHTTP(recorder, request)

	if handlerCalls != 0 || service.completeCall != 0 {
		t.Fatalf("handler calls=%d complete calls=%d", handlerCalls, service.completeCall)
	}
	envelope := apiDecodeEnvelope(t, recorder)
	if recorder.Code != http.StatusBadRequest || envelope.Code != apiCodeInvalid {
		t.Fatalf("response = %d/%d", recorder.Code, envelope.Code)
	}
}

func TestIdempotencyReplaysStoredResponseWithoutCallingHandler(t *testing.T) {
	service := &fakeIdempotencyService{claim: idempotency.ClaimResult{
		Snapshot: &idempotency.Snapshot{
			Status:  http.StatusOK,
			Headers: map[string]string{"Content-Type": "application/json"},
			Body:    []byte(`{"code":0,"replayed":true}`),
		},
	}}
	api := &API{idempotency: service}
	handlerCalls := 0
	handler := api.idempotent(func(http.ResponseWriter, *http.Request) {
		handlerCalls++
	})
	recorder := httptest.NewRecorder()

	handler.ServeHTTP(recorder, idempotentTestRequest())

	if handlerCalls != 0 {
		t.Fatalf("handler calls = %d", handlerCalls)
	}
	if recorder.Code != http.StatusOK || recorder.Body.String() != `{"code":0,"replayed":true}` {
		t.Fatalf("response = %d %s", recorder.Code, recorder.Body.String())
	}
}

func TestIdempotencyMapsConflictAndInProgress(t *testing.T) {
	tests := []struct {
		name string
		err  error
		code int
	}{
		{name: "conflict", err: idempotency.ErrConflict, code: apiCodeIdempotencyConflict},
		{name: "in progress", err: idempotency.ErrInProgress, code: apiCodeOperationRunning},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			service := &fakeIdempotencyService{claimErr: test.err}
			api := &API{idempotency: service}
			handler := api.idempotent(func(http.ResponseWriter, *http.Request) {
				t.Fatal("handler must not run")
			})
			recorder := httptest.NewRecorder()
			handler.ServeHTTP(recorder, idempotentTestRequest())
			envelope := apiDecodeEnvelope(t, recorder)
			if recorder.Code != http.StatusConflict || envelope.Code != test.code {
				t.Fatalf("response = %d/%d", recorder.Code, envelope.Code)
			}
		})
	}
}

func TestIdempotencyReleasesReservationForFailedMutation(t *testing.T) {
	service := &fakeIdempotencyService{claim: idempotency.ClaimResult{Acquired: true}}
	api := &API{idempotency: service}
	handler := api.idempotent(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusBadRequest)
		_, _ = w.Write([]byte(`{"code":4000}`))
	})
	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, idempotentTestRequest())
	if service.releaseCall != 1 || service.completeCall != 0 {
		t.Fatalf("release=%d complete=%d", service.releaseCall, service.completeCall)
	}
}

func idempotentTestRequest() *http.Request {
	request := httptest.NewRequest(http.MethodPost, "/api/test", nil)
	request.Header.Set("Idempotency-Key", "key-1")
	ctx := context.WithValue(
		request.Context(),
		apiPrincipalContextKey{},
		apiPrincipal{UserPublicID: "usr_owner"},
	)
	return request.WithContext(ctx)
}

var _ idempotency.Service = (*fakeIdempotencyService)(nil)
