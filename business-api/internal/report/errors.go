package report

import "github.com/Kuaghara/cognora/business-api/internal/apperr"

// 周报模块对外契约错误哨兵，统一映射至全站错误码。
var (
	ErrInvalidActor  = apperr.ErrUnauthenticated
	ErrInvalidInput  = apperr.Invalid("周报或文本生成参数不合法")
	ErrNotFound      = apperr.NotFound("目标学习空间不存在")
	ErrNoActiveSpace = apperr.ErrNoActiveSpace
	ErrAIUnavailable = apperr.UpstreamDown("AI 解读服务暂不可用", nil)
)
