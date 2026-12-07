// Package grpctransport 提供反向 BusinessToolService 与内部 HealthService 的 gRPC 服务端接入层。
package grpctransport

import (
	"context"
	"log/slog"
	"runtime/debug"
	"strings"
	"time"

	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/credentials"
	"google.golang.org/grpc/metadata"
	"google.golang.org/grpc/peer"
	"google.golang.org/grpc/status"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/security"
)

const (
	healthCheckMethod = "/cognora.v1.HealthService/Check"
	toolPingMethod    = "/cognora.v1.BusinessToolService/PingBusinessTool"
	toolExecuteMethod = "/cognora.v1.BusinessToolService/ExecuteBusinessTool"
)

// AuthConfig 控制反向 gRPC 服务的 mTLS 与委托 JWT 校验参数。
type AuthConfig struct {
	Verifier         *security.DelegatedAuth
	ExpectedIssuer   string
	ExpectedAudience string
	RequireMTLS      bool
}

func recoverUnary(logger *slog.Logger) grpc.UnaryServerInterceptor {
	return func(
		ctx context.Context,
		req any,
		info *grpc.UnaryServerInfo,
		handler grpc.UnaryHandler,
	) (resp any, err error) {
		defer func() {
			if rec := recover(); rec != nil {
				if logger != nil {
					logger.Error("grpc handler panicked",
						slog.String("method", info.FullMethod),
						slog.String("request_id", cognorautil.RequestIDFrom(ctx)),
						slog.Any("panic", rec),
						slog.String("stack", string(debug.Stack())),
					)
				}
				err = status.Error(codes.Internal, "internal service error")
			}
		}()
		return handler(ctx, req)
	}
}

func logUnary(logger *slog.Logger) grpc.UnaryServerInterceptor {
	return func(
		ctx context.Context,
		req any,
		info *grpc.UnaryServerInfo,
		handler grpc.UnaryHandler,
	) (any, error) {
		start := time.Now()
		reqID := incomingRequestID(ctx)
		ctx = cognorautil.WithRequestID(ctx, reqID)

		resp, err := handler(ctx, req)
		if logger != nil {
			logger.Info("grpc access",
				slog.String("method", info.FullMethod),
				slog.String("request_id", reqID),
				slog.String("code", status.Code(err).String()),
				slog.Int64("duration_ms", time.Since(start).Milliseconds()),
			)
		}
		return resp, err
	}
}

func authUnary(cfg AuthConfig) grpc.UnaryServerInterceptor {
	return func(
		ctx context.Context,
		req any,
		info *grpc.UnaryServerInfo,
		handler grpc.UnaryHandler,
	) (any, error) {
		if info.FullMethod == healthCheckMethod {
			return handler(ctx, req)
		}
		if cfg.RequireMTLS {
			if err := verifyMTLSPeer(ctx); err != nil {
				return nil, err
			}
		}
		if cfg.Verifier == nil {
			return nil, status.Error(codes.Unauthenticated, "internal auth verifier unavailable")
		}
		rawToken, err := extractBearerToken(ctx)
		if err != nil {
			return nil, err
		}
		claims, err := cfg.Verifier.Verify(rawToken, cfg.ExpectedIssuer, cfg.ExpectedAudience)
		if err != nil {
			return nil, status.Error(codes.Unauthenticated, "invalid delegated token")
		}
		if wantScope := requiredScope(info.FullMethod); wantScope != "" && claims.Scope != wantScope {
			return nil, status.Error(codes.PermissionDenied, "insufficient delegated token scope")
		}
		return handler(security.WithDelegated(ctx, claims), req)
	}
}

func verifyMTLSPeer(ctx context.Context) error {
	p, ok := peer.FromContext(ctx)
	if !ok || p.AuthInfo == nil {
		return status.Error(codes.Unauthenticated, "mTLS peer info missing")
	}
	tlsInfo, ok := p.AuthInfo.(credentials.TLSInfo)
	if !ok || len(tlsInfo.State.VerifiedChains) == 0 {
		return status.Error(codes.Unauthenticated, "mTLS client certificate required")
	}
	return nil
}

func extractBearerToken(ctx context.Context) (string, error) {
	md, ok := metadata.FromIncomingContext(ctx)
	if !ok {
		return "", status.Error(codes.Unauthenticated, "missing authorization metadata")
	}
	vals := md.Get("authorization")
	if len(vals) == 0 {
		return "", status.Error(codes.Unauthenticated, "missing authorization header")
	}
	tok, ok := strings.CutPrefix(strings.TrimSpace(vals[0]), "Bearer ")
	if !ok || strings.TrimSpace(tok) == "" {
		return "", status.Error(codes.Unauthenticated, "malformed bearer token")
	}
	return strings.TrimSpace(tok), nil
}

func incomingRequestID(ctx context.Context) string {
	if md, ok := metadata.FromIncomingContext(ctx); ok {
		if vals := md.Get("x-request-id"); len(vals) > 0 && strings.TrimSpace(vals[0]) != "" {
			return strings.TrimSpace(vals[0])
		}
	}
	return cognorautil.NewPrefixedID("req")
}

func requiredScope(method string) string {
	switch method {
	case toolPingMethod:
		return security.ScopeToolPing
	case toolExecuteMethod:
		return security.ScopeToolExecute
	default:
		return ""
	}
}
