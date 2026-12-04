package wrongbook

import "github.com/Kuaghara/cognora/business-api/internal/apperr"

// 错题本领域对外契约错误哨兵，统一映射至 docs/03 错误码表。
var (
	// ErrNotFound 表示错题不存在或无权访问（404 / 4040）。
	ErrNotFound = apperr.ErrNotFound
	// ErrNoActiveSpace 表示用户没有激活学习空间（409 / 4091）。
	ErrNoActiveSpace = apperr.ErrNoActiveSpace
	// ErrInvalidInput 表示错题参数或业务规则不合法（400 / 4000）。
	ErrInvalidInput = apperr.Invalid("错题请求参数不合法")
	// ErrPublicIDRange 表示 wrongBookPublicId 4 位十进制分段已耗尽（409 / 4098）。
	ErrPublicIDRange = apperr.ErrWrongIDExhausted
	// ErrConflict 表示写入发生并发或唯一键冲突（409 / 4093）。
	ErrConflict = apperr.ErrConflict
	// ErrAIUnavailable 表示 OCR 文本纠错服务暂不可用（503 / 5023）。
	ErrAIUnavailable = apperr.UpstreamDown("文本纠错服务暂不可用", nil)
)
