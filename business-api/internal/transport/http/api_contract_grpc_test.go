package httptransport

import (
	"fmt"
	"net/http"
	"testing"

	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

func TestClassifyGRPCError(t *testing.T) {
	tests := []struct {
		name   string
		err    error
		status int
		code   int
	}{
		{
			name:   "not found",
			err:    status.Error(codes.NotFound, "conversation missing"),
			status: http.StatusNotFound,
			code:   apiCodeNotFound,
		},
		{
			name:   "resource exhausted",
			err:    status.Error(codes.ResourceExhausted, "rate limited"),
			status: http.StatusTooManyRequests,
			code:   apiCodeRateLimited,
		},
		{
			name:   "deadline exceeded",
			err:    status.Error(codes.DeadlineExceeded, "provider timeout"),
			status: http.StatusGatewayTimeout,
			code:   apiCodeAIServiceTimeout,
		},
		{
			name:   "unavailable",
			err:    status.Error(codes.Unavailable, "connection refused"),
			status: http.StatusServiceUnavailable,
			code:   apiCodeAIServiceUnavailable,
		},
		{
			name:   "stale lease",
			err:    status.Error(codes.Aborted, "lease generation mismatch"),
			status: http.StatusConflict,
			code:   apiCodeLeaseRejected,
		},
		{
			name:   "quick session expired",
			err:    status.Error(codes.FailedPrecondition, "quick session expired"),
			status: http.StatusConflict,
			code:   apiCodeQuickSessionExpired,
		},
		{
			name:   "judge session expired",
			err:    status.Error(codes.FailedPrecondition, "judge session completed"),
			status: http.StatusConflict,
			code:   apiCodeJudgeSessionExpired,
		},
		{
			name:   "waiting state rejected",
			err:    status.Error(codes.FailedPrecondition, "run is waiting approval"),
			status: http.StatusConflict,
			code:   apiCodeRunStateRejected,
		},
		{
			name:   "wrapped status",
			err:    fmt.Errorf("resume run: %w", status.Error(codes.Unavailable, "down")),
			status: http.StatusServiceUnavailable,
			code:   apiCodeAIServiceUnavailable,
		},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			problem := apiClassifyError(test.err)
			if problem.status != test.status || problem.code != test.code {
				t.Fatalf("problem = %d/%d, want %d/%d", problem.status, problem.code, test.status, test.code)
			}
		})
	}
}
