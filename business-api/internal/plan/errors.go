package plan

import "github.com/Kuaghara/cognora/business-api/internal/apperr"

var (
	// ErrNotFound 表示学习计划不存在或不属于当前用户与空间。
	ErrNotFound = apperr.NotFound("学习计划不存在")
	// ErrTaskNotFound 表示学习任务不存在或不属于目标计划。
	ErrTaskNotFound = apperr.NotFound("学习任务不存在")
)
