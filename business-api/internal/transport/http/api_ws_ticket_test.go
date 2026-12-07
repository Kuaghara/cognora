package httptransport

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/wsticket"
)

func TestWSTicketHandlerIssuesTicketForBearerUserAndActiveSpaceBinding(t *testing.T) {
	expiresAt := time.Date(2026, 11, 21, 10, 1, 0, 0, time.UTC)
	tickets := &fakeWSTicketService{issueResult: wsticket.TicketDTO{
		Ticket:    "opaque-ticket",
		ExpiresAt: expiresAt,
	}}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{
		UserPublicID: "usr_owner",
		Username:     "demo",
	}}
	handler := newWSTicketTestHandler(t, tickets, verifier)

	recorder := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/auth/ws-ticket",
		`{"purpose":"RECITE","resourceId":"recite_01"}`,
		"access-token",
		"req-ws-ticket",
	)
	envelope := apiAssertCode(t, recorder, http.StatusOK, apiCodeOK)

	if verifier.lastToken != "access-token" {
		t.Fatalf("verified token = %q", verifier.lastToken)
	}
	if tickets.calls != 1 {
		t.Fatalf("Issue calls = %d, want 1", tickets.calls)
	}
	if tickets.lastInput.UserPublicID != "usr_owner" ||
		tickets.lastInput.Purpose != wsticket.PurposeRecite ||
		tickets.lastInput.ResourceID != "recite_01" {
		t.Fatalf("Issue input = %#v", tickets.lastInput)
	}
	var data struct {
		Ticket    string `json:"ticket"`
		ExpiresAt string `json:"expiresAt"`
	}
	if err := json.Unmarshal(envelope.Data, &data); err != nil {
		t.Fatalf("decode ticket data: %v", err)
	}
	if data.Ticket != "opaque-ticket" || data.ExpiresAt != "2026-11-21T10:01:00Z" {
		t.Fatalf("ticket response = %#v", data)
	}
}

func TestWSTicketHandlerRequiresValidBearerBeforeReadingBody(t *testing.T) {
	tests := []struct {
		name     string
		token    string
		verifier *fakeAccessTokenVerifier
	}{
		{name: "missing token", verifier: &fakeAccessTokenVerifier{}},
		{name: "invalid token", token: "bad-token", verifier: &fakeAccessTokenVerifier{err: errors.New("invalid")}},
		{name: "empty principal", token: "access-token", verifier: &fakeAccessTokenVerifier{}},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			tickets := &fakeWSTicketService{}
			handler := newWSTicketTestHandler(t, tickets, test.verifier)
			recorder := apiPerformRequest(
				t,
				handler,
				http.MethodPost,
				"/api/auth/ws-ticket",
				`{"purpose":"RECITE"}`,
				test.token,
				"",
			)
			apiAssertCode(t, recorder, http.StatusUnauthorized, apiCodeUnauthenticated)
			if tickets.calls != 0 {
				t.Fatalf("Issue calls = %d, want 0", tickets.calls)
			}
		})
	}
}

func TestWSTicketHandlerMapsInvalidInputAndTicketErrors(t *testing.T) {
	tests := []struct {
		name       string
		body       string
		serviceErr error
		wantStatus int
		wantCode   int
	}{
		{
			name:       "empty purpose",
			body:       `{"purpose":""}`,
			wantStatus: http.StatusBadRequest,
			wantCode:   apiCodeInvalid,
		},
		{
			name:       "service invalid purpose",
			body:       `{"purpose":"OTHER"}`,
			serviceErr: wsticket.ErrInvalidInput,
			wantStatus: http.StatusBadRequest,
			wantCode:   apiCodeInvalid,
		},
		{
			name:       "invalid or used ticket",
			body:       `{"purpose":"RECITE","resourceId":"recite_01"}`,
			serviceErr: wsticket.ErrInvalidTicket,
			wantStatus: http.StatusUnauthorized,
			wantCode:   apiCodeWSTicketInvalid,
		},
		{
			name:       "no active space",
			body:       `{"purpose":"READING","resourceId":"material_1"}`,
			serviceErr: wsticket.ErrNoActiveSpace,
			wantStatus: http.StatusConflict,
			wantCode:   apiCodeNoActiveSpace,
		},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			tickets := &fakeWSTicketService{issueErr: test.serviceErr}
			verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_owner"}}
			handler := newWSTicketTestHandler(t, tickets, verifier)
			recorder := apiPerformRequest(
				t,
				handler,
				http.MethodPost,
				"/api/auth/ws-ticket",
				test.body,
				"access-token",
				"",
			)
			apiAssertCode(t, recorder, test.wantStatus, test.wantCode)
		})
	}
}

func TestWSTicketHandlerRejectsMalformedOrUnexpectedJSON(t *testing.T) {
	tests := []string{
		``,
		`[]`,
		`{"purpose":"RECITE","unknown":true}`,
		`{"purpose":"RECITE"} {}`,
		`{"purpose":"RECITE","resourceId":42}`,
	}
	for _, body := range tests {
		tickets := &fakeWSTicketService{}
		verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_owner"}}
		handler := newWSTicketTestHandler(t, tickets, verifier)
		recorder := apiPerformRequest(
			t,
			handler,
			http.MethodPost,
			"/api/auth/ws-ticket",
			body,
			"access-token",
			"",
		)
		apiAssertCode(t, recorder, http.StatusBadRequest, apiCodeInvalid)
		if tickets.calls != 0 {
			t.Fatalf("Issue calls = %d, want 0 for body %q", tickets.calls, body)
		}
	}
}

func TestWSTicketHandlerRejectsUnsupportedMethod(t *testing.T) {
	handler := newWSTicketTestHandler(
		t,
		&fakeWSTicketService{},
		&fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_owner"}},
	)
	recorder := apiPerformRequest(t, handler, http.MethodGet, "/api/auth/ws-ticket", "", "access-token", "")
	if recorder.Code != http.StatusMethodNotAllowed {
		t.Fatalf("status = %d, want %d", recorder.Code, http.StatusMethodNotAllowed)
	}
	if allow := recorder.Header().Get("Allow"); allow != http.MethodPost {
		t.Fatalf("Allow = %q, want POST", allow)
	}
}

func TestNewWSTicketHandlerValidatesDependencies(t *testing.T) {
	if _, err := NewWSTicketHandler(WSTicketDependencies{}); err == nil {
		t.Fatal("NewWSTicketHandler() error = nil, want missing service error")
	}
	if _, err := NewWSTicketHandler(WSTicketDependencies{
		Tickets: &fakeWSTicketService{},
	}); err == nil {
		t.Fatal("NewWSTicketHandler() error = nil, want missing verifier error")
	}
}

func TestWSTicketRouteIsMountedInAPIRouterWithBearerIdentity(t *testing.T) {
	expiresAt := time.Date(2026, 11, 21, 10, 1, 0, 0, time.UTC)
	tickets := &fakeWSTicketService{issueResult: wsticket.TicketDTO{
		Ticket:    "integrated-ticket",
		ExpiresAt: expiresAt,
	}}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{
		UserPublicID: "usr_integrated",
	}}
	dependencies := apiTestDependencies(&fakeAuthService{}, &fakeSpaceService{}, verifier)
	dependencies.Tickets = tickets
	handler := apiNewTestRouterWithDependencies(t, dependencies)

	response := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/auth/ws-ticket?userId=usr_attacker",
		`{"purpose":"ASSISTANT","resourceId":"run_01"}`,
		"access-token",
		"req-ws-integrated",
	)
	envelope := apiAssertCode(t, response, http.StatusOK, apiCodeOK)
	if tickets.calls != 1 {
		t.Fatalf("Issue calls = %d, want 1", tickets.calls)
	}
	if tickets.lastInput.UserPublicID != "usr_integrated" ||
		tickets.lastInput.Purpose != wsticket.PurposeAssistant ||
		tickets.lastInput.ResourceID != "run_01" {
		t.Fatalf("Issue input = %#v", tickets.lastInput)
	}
	var data wsticket.TicketDTO
	if err := json.Unmarshal(envelope.Data, &data); err != nil {
		t.Fatalf("decode ticket data: %v", err)
	}
	if data.Ticket != "integrated-ticket" || !data.ExpiresAt.Equal(expiresAt) {
		t.Fatalf("ticket response = %#v", data)
	}
}

func newWSTicketTestHandler(
	t *testing.T,
	tickets WSTicketService,
	verifier AccessTokenVerifier,
) http.Handler {
	t.Helper()
	handler, err := NewWSTicketHandler(WSTicketDependencies{
		Tickets:             tickets,
		AccessTokenVerifier: verifier,
	})
	if err != nil {
		t.Fatalf("NewWSTicketHandler() error = %v", err)
	}
	return handler
}

type fakeWSTicketService struct {
	calls         int
	consumeCalls  int
	lastInput     wsticket.IssueInput
	lastConsume   wsticket.ConsumeInput
	issueResult   wsticket.TicketDTO
	consumeResult wsticket.ConsumedTicket
	issueErr      error
	consumeErr    error
}

func (f *fakeWSTicketService) Issue(
	_ context.Context,
	input wsticket.IssueInput,
) (wsticket.TicketDTO, error) {
	f.calls++
	f.lastInput = input
	return f.issueResult, f.issueErr
}

func (f *fakeWSTicketService) Consume(
	_ context.Context,
	input wsticket.ConsumeInput,
) (wsticket.ConsumedTicket, error) {
	f.consumeCalls++
	f.lastConsume = input
	return f.consumeResult, f.consumeErr
}
