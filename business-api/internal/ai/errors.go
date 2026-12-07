package ai

import (
	"context"
	"errors"

	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

// mapRPCError 将上游 gRPC 状态码统一收敛为 *apperr.Error，保留上游取消语义。
func mapRPCError(err error) error {
	if err == nil {
		return nil
	}
	if errors.Is(err, context.Canceled) {
		return context.Canceled
	}
	if errors.Is(err, context.DeadlineExceeded) {
		return apperr.UpstreamTimeout("AI 服务响应超时", err)
	}
	st, ok := status.FromError(err)
	if !ok {
		return apperr.UpstreamFailed("AI 服务调用失败", err)
	}
	switch st.Code() {
	case codes.Canceled:
		return context.Canceled
	case codes.InvalidArgument:
		return apperr.Wrap(apperr.CodeInvalid, "AI 请求参数不合法", err)
	case codes.Unauthenticated:
		return apperr.Wrap(apperr.CodeUnauthenticated, "内部认证失败", err)
	case codes.PermissionDenied:
		return apperr.Wrap(apperr.CodeForbidden, "无权调用该 AI 能力", err)
	case codes.NotFound:
		return apperr.Wrap(apperr.CodeNotFound, "AI 目标资源不存在", err)
	case codes.FailedPrecondition:
		return apperr.Wrap(apperr.CodeAISchemaInvalid, "AI 输出格式校验失败", err)
	case codes.ResourceExhausted:
		return apperr.Wrap(apperr.CodeRateLimited, "AI 推理队列繁忙，请稍后重试", err)
	case codes.DeadlineExceeded:
		return apperr.UpstreamTimeout("AI 服务响应超时", err)
	case codes.Unavailable:
		return apperr.UpstreamDown("AI 服务暂不可用", err)
	default:
		return apperr.UpstreamFailed("AI 服务调用失败", err)
	}
}
