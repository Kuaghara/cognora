package ai

import (
	"context"
	"errors"
	"fmt"
	"strings"

	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials"

	cognorav1 "github.com/Kuaghara/cognora/api/proto/gen/go/cognora/v1"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/config"
	"github.com/Kuaghara/cognora/business-api/internal/security"
)

var _ Service = (*Client)(nil)

// Config 控制指向无状态 ai-service 的单一 gRPC 连接配置。
type Config struct {
	Target          string
	Creds           credentials.TransportCredentials
	DelegatedAuth   *security.DelegatedAuth
	MaxRecvMsgBytes int
	MaxSendMsgBytes int
	DialOptions     []grpc.DialOption
}

// Client 复用单个 gRPC 连接调用 AssistantHarnessService、InferenceService 与 HealthService。
type Client struct {
	conn      *grpc.ClientConn
	health    cognorav1.HealthServiceClient
	harness   cognorav1.AssistantHarnessServiceClient
	inference cognorav1.InferenceServiceClient
}

// NewClient 创建单一复用的 gRPC 客户端；未显式传入 TransportCredentials 时强制失败，严禁静默明文。
func NewClient(cfg Config) (*Client, error) {
	target := strings.TrimSpace(cfg.Target)
	if target == "" {
		return nil, errors.New("ai-service gRPC target is required")
	}
	if cfg.Creds == nil {
		return nil, errors.New("gRPC transport credentials are required (insecure fallback forbidden)")
	}
	maxRecv := cfg.MaxRecvMsgBytes
	if maxRecv <= 0 {
		maxRecv = config.DefaultGRPCMaxBytes
	}
	maxSend := cfg.MaxSendMsgBytes
	if maxSend <= 0 {
		maxSend = config.DefaultGRPCMaxBytes
	}

	opts := make([]grpc.DialOption, 0, len(cfg.DialOptions)+4)
	opts = append(opts,
		grpc.WithTransportCredentials(cfg.Creds),
		grpc.WithDefaultCallOptions(
			grpc.MaxCallRecvMsgSize(maxRecv),
			grpc.MaxCallSendMsgSize(maxSend),
		),
		grpc.WithChainUnaryInterceptor(unaryAuthInterceptor(cfg.DelegatedAuth)),
		grpc.WithChainStreamInterceptor(streamAuthInterceptor(cfg.DelegatedAuth)),
	)
	opts = append(opts, cfg.DialOptions...)

	conn, err := grpc.NewClient(target, opts...)
	if err != nil {
		return nil, fmt.Errorf("dial ai-service: %w", err)
	}
	return &Client{
		conn:      conn,
		health:    cognorav1.NewHealthServiceClient(conn),
		harness:   cognorav1.NewAssistantHarnessServiceClient(conn),
		inference: cognorav1.NewInferenceServiceClient(conn),
	}, nil
}

// Close 关闭底层复用的 gRPC 连接。
func (c *Client) Close() error {
	if c == nil || c.conn == nil {
		return nil
	}
	return c.conn.Close()
}

// CheckHealth 探测 ai-service 内部 gRPC 健康状态。
func (c *Client) CheckHealth(ctx context.Context) error {
	resp, err := c.health.Check(ctx, &cognorav1.CheckRequest{Service: "ai-service"})
	if err != nil {
		return mapRPCError(err)
	}
	if resp.GetStatus() != cognorav1.HealthStatus_HEALTH_STATUS_SERVING {
		return apperr.UpstreamDown("AI 服务未就绪", nil)
	}
	return nil
}
