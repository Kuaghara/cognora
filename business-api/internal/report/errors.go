package report

import (
	"context"
	"strings"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

// 周报模块对外契约错误哨兵，统一映射至全站错误码。
var (
	ErrInvalidActor  = apperr.ErrUnauthenticated
	ErrInvalidInput  = apperr.Invalid("周报或文本生成参数不合法")
	ErrNotFound      = apperr.NotFound("目标学习空间不存在")
	ErrNoActiveSpace = apperr.ErrNoActiveSpace
	ErrAIUnavailable = apperr.UpstreamDown("AI 解读服务暂不可用", nil)
)

func mapHarnessErr(code, msg string) error {
	c := strings.ToUpper(strings.TrimSpace(code))
	m := strings.TrimSpace(msg)
	switch c {
	case "CANCELLED":
		return context.Canceled
	case "4000", "INVALID_ARGUMENT":
		if m == "" {
			return ErrInvalidInput
		}
		return apperr.Invalid(m)
	case "4220":
		if m == "" {
			m = "AI 输出校验失败"
		}
		return apperr.New(apperr.CodeAISchemaInvalid, m)
	case "4290", "RESOURCE_EXHAUSTED":
		if m == "" {
			m = "AI 请求过于频繁，请稍后重试"
		}
		return apperr.RateLimited(m)
	case "5021", "DEADLINE_EXCEEDED":
		if m == "" {
			m = "AI 服务响应超时，请稍后重试"
		}
		return apperr.UpstreamTimeout(m, nil)
	case "5023", "UNAVAILABLE":
		if m == "" {
			return ErrAIUnavailable
		}
		return apperr.UpstreamDown(m, nil)
	default:
		if m == "" {
			m = "AI 生成处理失败，请稍后重试"
		}
		return apperr.UpstreamFailed(m, nil)
	}
}
