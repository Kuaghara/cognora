package grpctransport

import (
	"context"
	"errors"
	"log/slog"

	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials"

	cognorav1 "github.com/Kuaghara/cognora/api/proto/gen/go/cognora/v1"

	"github.com/Kuaghara/cognora/business-api/internal/config"
	"github.com/Kuaghara/cognora/business-api/internal/security"
)

// Deps 聚合构造内部 gRPC 服务端所需的依赖（超过 3 项统一通过 Deps 注入）。
type Deps struct {
	Creds            credentials.TransportCredentials
	Logger           *slog.Logger
	DelegatedAuth    *security.DelegatedAuth
	ExpectedIssuer   string
	ExpectedAudience string
	RequireMTLS      bool
	MaxRecvMsgBytes  int
	MaxSendMsgBytes  int
	HealthCheck      func(context.Context) error
	ToolExecutor     ToolExecutor
}

// NewServer 构造挂载 3 条全局拦截器与 12 MB 消息上限的 gRPC 服务端，禁止空凭据明文回退。
func NewServer(d Deps) (*grpc.Server, error) {
	if d.Creds == nil {
		return nil, errors.New("gRPC server credentials are required (insecure fallback forbidden)")
	}
	maxRecv := d.MaxRecvMsgBytes
	if maxRecv <= 0 {
		maxRecv = config.DefaultGRPCMaxBytes
	}
	maxSend := d.MaxSendMsgBytes
	if maxSend <= 0 {
		maxSend = config.DefaultGRPCMaxBytes
	}

	authCfg := AuthConfig{
		Verifier:         d.DelegatedAuth,
		ExpectedIssuer:   d.ExpectedIssuer,
		ExpectedAudience: d.ExpectedAudience,
		RequireMTLS:      d.RequireMTLS,
	}
	srv := grpc.NewServer(
		grpc.Creds(d.Creds),
		grpc.MaxRecvMsgSize(maxRecv),
		grpc.MaxSendMsgSize(maxSend),
		grpc.ChainUnaryInterceptor(
			recoverUnary(d.Logger),
			logUnary(d.Logger),
			authUnary(authCfg),
		),
	)
	cognorav1.RegisterHealthServiceServer(srv, NewHealthServer(d.HealthCheck))
	cognorav1.RegisterBusinessToolServiceServer(srv, NewBusinessToolServer(d.ToolExecutor))
	return srv, nil
}
