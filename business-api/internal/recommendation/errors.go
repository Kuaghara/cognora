package recommendation

import "github.com/Kuaghara/cognora/business-api/internal/apperr"

// 推荐模块对外契约错误哨兵，可直接通过 errors.Is 匹配或透传给 HTTP 唯一错误出口。
var (
	ErrInvalidActor  = apperr.ErrUnauthenticated
	ErrInvalidInput  = apperr.Invalid("推荐参数不合法")
	ErrNotFound      = apperr.NotFound("推荐题不存在")
	ErrNoActiveSpace = apperr.ErrNoActiveSpace
	ErrSchemaInvalid = apperr.New(apperr.CodeAISchemaInvalid, "AI 推荐输出校验失败")
)
