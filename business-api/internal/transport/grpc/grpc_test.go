package grpctransport

import (
	"context"
	"errors"
	"io"
	"log/slog"
	"net"
	"testing"
	"time"

	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/credentials/insecure"
	"google.golang.org/grpc/metadata"
	"google.golang.org/grpc/status"
	"google.golang.org/grpc/test/bufconn"

	cognorav1 "github.com/Kuaghara/cognora/api/proto/gen/go/cognora/v1"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/security"
)

type stubToolExec struct {
	fn func(context.Context, ToolCommand) (ToolOutcome, error)
}

func (s stubToolExec) Execute(ctx context.Context, cmd ToolCommand) (ToolOutcome, error) {
	return s.fn(ctx, cmd)
}

func startTestGRPC(
	t *testing.T,
	healthFn func(context.Context) error,
	exec ToolExecutor,
) (*grpc.ClientConn, *security.DelegatedAuth) {
	t.Helper()
	auth, err := security.NewDelegatedAuth(security.DelegatedConfig{
		Secret:    []byte("0123456789abcdef0123456789abcdef"),
		Issuer:    "ai-service",
		Audience:  "business-api",
		TTL:       5 * time.Minute,
		ClockSkew: 30 * time.Second,
	})
	if err != nil {
		t.Fatal(err)
	}
	srv, err := NewServer(Deps{
		Creds:            insecure.NewCredentials(),
		Logger:           cognorautil.NewLogger(io.Discard, slog.LevelError),
		DelegatedAuth:    auth,
		ExpectedIssuer:   "ai-service",
		ExpectedAudience: "business-api",
		RequireMTLS:      false,
		HealthCheck:      healthFn,
		ToolExecutor:     exec,
	})
	if err != nil {
		t.Fatal(err)
	}

	lis := bufconn.Listen(1 << 20)
	go func() { _ = srv.Serve(lis) }()
	t.Cleanup(func() {
		srv.Stop()
		_ = lis.Close()
	})

	conn, err := grpc.NewClient(
		"passthrough:///bufnet",
		grpc.WithTransportCredentials(insecure.NewCredentials()),
		grpc.WithContextDialer(func(context.Context, string) (net.Conn, error) {
			return lis.Dial()
		}),
	)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = conn.Close() })
	return conn, auth
}

func TestNewServerForbidsNilCreds(t *testing.T) {
	if _, err := NewServer(Deps{}); err == nil {
		t.Fatalf("expected error when credentials are nil")
	}
}

func TestHealthServiceBypassesJWT(t *testing.T) {
	conn, _ := startTestGRPC(t, func(context.Context) error { return nil }, nil)
	hc := cognorav1.NewHealthServiceClient(conn)
	resp, err := hc.Check(context.Background(), &cognorav1.CheckRequest{Service: "business-api"})
	if err != nil || resp.GetStatus() != cognorav1.HealthStatus_HEALTH_STATUS_SERVING {
		t.Fatalf("Check() = (%+v, %v), want SERVING", resp, err)
	}

	connDown, _ := startTestGRPC(t, func(context.Context) error { return errors.New("db down") }, nil)
	respDown, err := cognorav1.NewHealthServiceClient(connDown).Check(
		context.Background(),
		&cognorav1.CheckRequest{},
	)
	if err != nil || respDown.GetStatus() != cognorav1.HealthStatus_HEALTH_STATUS_NOT_SERVING {
		t.Fatalf("Check(down) = (%+v, %v), want NOT_SERVING", respDown, err)
	}
}

func TestBusinessToolAuthAllowlistAndErrors(t *testing.T) {
	var gotCmd ToolCommand
	exec := stubToolExec{fn: func(_ context.Context, cmd ToolCommand) (ToolOutcome, error) {
		gotCmd = cmd
		switch cmd.ArgumentsJSON {
		case `{"mode":"bizerr"}`:
			return ToolOutcome{}, apperr.NotFound("计划不存在")
		case `{"mode":"syserr"}`:
			return ToolOutcome{}, errors.New("mysql crashed")
		case `{"mode":"panic"}`:
			panic("unexpected nil")
		default:
			return ToolOutcome{ResultJSON: `{"ok":true}`}, nil
		}
	}}
	conn, auth := startTestGRPC(t, nil, exec)
	cli := cognorav1.NewBusinessToolServiceClient(conn)

	// Missing token -> Unauthenticated.
	if _, err := cli.ExecuteBusinessTool(context.Background(), &cognorav1.ExecuteBusinessToolRequest{
		RequestId: "r1",
		ToolName:  "plan_query",
	}); status.Code(err) != codes.Unauthenticated {
		t.Fatalf("missing token code = %v, want Unauthenticated", status.Code(err))
	}

	tok, err := auth.Sign(security.DelegatedClaims{
		Scope:        security.ScopeToolExecute,
		UserID:       "u1",
		SpaceID:      "s1",
		AllowedTools: []string{"plan_query", "wrongbook_query"},
	})
	if err != nil {
		t.Fatal(err)
	}
	authedCtx := metadata.AppendToOutgoingContext(
		context.Background(),
		"authorization", "Bearer "+tok,
		"x-request-id", "req-99",
	)

	// Allowed read-only tool succeeds with verified claims injected.
	resp, err := cli.ExecuteBusinessTool(authedCtx, &cognorav1.ExecuteBusinessToolRequest{
		RequestId:     "req-99",
		RunId:         "run-1",
		ToolName:      "plan_query",
		ArgumentsJson: `{"range":"THIS_WEEK"}`,
	})
	if err != nil || resp.GetIsError() || resp.GetResultJson() != `{"ok":true}` {
		t.Fatalf("ExecuteBusinessTool(ok) = (%+v, %v)", resp, err)
	}
	if gotCmd.UserID != "u1" || gotCmd.SpaceID != "s1" {
		t.Fatalf("unexpected cmd identity: %+v", gotCmd)
	}

	// Forbidden high-risk tool plan_create -> PermissionDenied.
	if _, err := cli.ExecuteBusinessTool(authedCtx, &cognorav1.ExecuteBusinessToolRequest{
		RequestId: "req-99",
		ToolName:  "plan_create",
	}); status.Code(err) != codes.PermissionDenied {
		t.Fatalf("plan_create code = %v, want PermissionDenied", status.Code(err))
	}

	// Tool not in AllowedTools -> PermissionDenied.
	if _, err := cli.ExecuteBusinessTool(authedCtx, &cognorav1.ExecuteBusinessToolRequest{
		RequestId: "req-99",
		ToolName:  "report_query",
	}); status.Code(err) != codes.PermissionDenied {
		t.Fatalf("unlisted tool code = %v, want PermissionDenied", status.Code(err))
	}

	// Business error returns nil gRPC error with IsError=true and ErrorCode="4040".
	bizResp, err := cli.ExecuteBusinessTool(authedCtx, &cognorav1.ExecuteBusinessToolRequest{
		RequestId:     "req-99",
		ToolName:      "plan_query",
		ArgumentsJson: `{"mode":"bizerr"}`,
	})
	if err != nil || !bizResp.GetIsError() || bizResp.GetErrorCode() != "4040" {
		t.Fatalf("biz error resp = (%+v, %v)", bizResp, err)
	}

	// System error -> codes.Internal.
	if _, err := cli.ExecuteBusinessTool(authedCtx, &cognorav1.ExecuteBusinessToolRequest{
		RequestId:     "req-99",
		ToolName:      "plan_query",
		ArgumentsJson: `{"mode":"syserr"}`,
	}); status.Code(err) != codes.Internal {
		t.Fatalf("syserr code = %v, want Internal", status.Code(err))
	}

	// Panic recovered -> codes.Internal without crashing server.
	if _, err := cli.ExecuteBusinessTool(authedCtx, &cognorav1.ExecuteBusinessToolRequest{
		RequestId:     "req-99",
		ToolName:      "plan_query",
		ArgumentsJson: `{"mode":"panic"}`,
	}); status.Code(err) != codes.Internal {
		t.Fatalf("panic code = %v, want Internal", status.Code(err))
	}
}

func TestBusinessToolRejectsEmptyAllowedTools(t *testing.T) {
	exec := stubToolExec{fn: func(_ context.Context, _ ToolCommand) (ToolOutcome, error) {
		return ToolOutcome{ResultJSON: `{"ok":true}`}, nil
	}}
	conn, auth := startTestGRPC(t, nil, exec)
	cli := cognorav1.NewBusinessToolServiceClient(conn)

	// Empty AllowedTools (e.g. APPROVAL_SUMMARY tool-less turn) -> PermissionDenied.
	tok, err := auth.Sign(security.DelegatedClaims{
		Scope:   security.ScopeToolExecute,
		UserID:  "u1",
		SpaceID: "s1",
	})
	if err != nil {
		t.Fatal(err)
	}
	ctx := metadata.AppendToOutgoingContext(
		context.Background(),
		"authorization", "Bearer "+tok,
	)
	if _, err := cli.ExecuteBusinessTool(ctx, &cognorav1.ExecuteBusinessToolRequest{
		RequestId: "req-empty-tools",
		ToolName:  "plan_query",
	}); status.Code(err) != codes.PermissionDenied {
		t.Fatalf("empty AllowedTools code = %v, want PermissionDenied", status.Code(err))
	}
}
