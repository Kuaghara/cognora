package reading

import "github.com/Kuaghara/cognora/business-api/internal/apperr"

// 阅读模块对外契约错误哨兵，统一映射至全站错误码。
var (
	ErrInvalidActor      = apperr.ErrUnauthenticated
	ErrInvalidInput      = apperr.Invalid("阅读请求参数不合法")
	ErrSelectionMismatch = apperr.Invalid("选中文本不属于当前锚点章节")
	ErrMaterialNotFound  = apperr.NotFound("阅读资料不存在")
	ErrSectionNotFound   = apperr.NotFound("阅读章节不存在")
	ErrNoActiveSpace     = apperr.ErrNoActiveSpace
	ErrAIUnavailable     = apperr.UpstreamDown("阅读快捷 AI 服务暂不可用", nil)
)
