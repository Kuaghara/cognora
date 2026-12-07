package grpctransport

import (
	"context"

	cognorav1 "github.com/Kuaghara/cognora/api/proto/gen/go/cognora/v1"
)

// HealthServer 实现内部 gRPC HealthService.Check 探活。
type HealthServer struct {
	cognorav1.UnimplementedHealthServiceServer
	check func(context.Context) error
}

// NewHealthServer 构造内部健康检查适配器；check 为空时恒返回 SERVING。
func NewHealthServer(check func(context.Context) error) *HealthServer {
	return &HealthServer{check: check}
}

// Check 执行只读依赖健康检查并返回标准枚举状态。
func (h *HealthServer) Check(
	ctx context.Context,
	req *cognorav1.CheckRequest,
) (*cognorav1.CheckResponse, error) {
	service := req.GetService()
	if service == "" {
		service = "business-api"
	}
	if h.check != nil {
		if err := h.check(ctx); err != nil {
			return &cognorav1.CheckResponse{
				Status:  cognorav1.HealthStatus_HEALTH_STATUS_NOT_SERVING,
				Service: service,
			}, nil
		}
	}
	return &cognorav1.CheckResponse{
		Status:  cognorav1.HealthStatus_HEALTH_STATUS_SERVING,
		Service: service,
	}, nil
}
