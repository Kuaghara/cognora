package apperr

import (
	"errors"
	"strings"
	"testing"
)

func TestHTTPStatusMapping(t *testing.T) {
	tests := []struct {
		name   string
		code   int
		status int
	}{
		{name: "invalid", code: CodeInvalid, status: 400},
		{name: "unauth", code: CodeUnauthenticated, status: 401},
		{name: "replayed", code: CodeTokenReplayed, status: 401},
		{name: "ws ticket", code: CodeWSTicketInvalid, status: 401},
		{name: "forbidden", code: CodeForbidden, status: 403},
		{name: "not found", code: CodeNotFound, status: 404},
		{name: "no active space", code: CodeNoActiveSpace, status: 409},
		{name: "dedup", code: CodeDedupConflict, status: 409},
		{name: "run conflict", code: CodeRunConflict, status: 409},
		{name: "photo expired", code: CodePhotoRefExpired, status: 409},
		{name: "invalid state", code: CodeInvalidRunState, status: 409},
		{name: "wrong id exhausted", code: CodeWrongIDExhausted, status: 409},
		{name: "ai schema", code: CodeAISchemaInvalid, status: 422},
		{name: "rate limited", code: CodeRateLimited, status: 429},
		{name: "internal", code: CodeInternal, status: 500},
		{name: "upstream failed", code: CodeUpstreamFailed, status: 502},
		{name: "upstream timeout", code: CodeUpstreamTimeout, status: 504},
		{name: "upstream down", code: CodeUpstreamDown, status: 503},
		{name: "unknown fallback", code: 9999, status: 500},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			if got := HTTPStatusOf(tc.code); got != tc.status {
				t.Fatalf("HTTPStatusOf(%d) = %d, want %d", tc.code, got, tc.status)
			}
		})
	}
}

func TestErrorWrappingAndSentinels(t *testing.T) {
	root := errors.New("dial tcp timeout")
	wrapped := ErrNotFound.WithMessage("学习计划不存在").WithCause(root)

	if !errors.Is(wrapped, ErrNotFound) {
		t.Fatalf("expected wrapped error to match ErrNotFound")
	}
	if !errors.Is(wrapped, root) {
		t.Fatalf("expected wrapped error to unwrap to root cause")
	}
	if ErrNotFound.Message != "资源不存在" || ErrNotFound.Cause != nil {
		t.Fatalf("global sentinel ErrNotFound was mutated: %+v", ErrNotFound)
	}

	var bizErr *Error
	if !errors.As(wrapped, &bizErr) {
		t.Fatalf("errors.As failed")
	}
	if bizErr.HTTPStatus != 404 || bizErr.Code != CodeNotFound {
		t.Fatalf("unexpected status/code: %+v", bizErr)
	}
	if !strings.Contains(wrapped.Error(), "dial tcp timeout") {
		t.Fatalf("Error() missing cause: %s", wrapped.Error())
	}
}
