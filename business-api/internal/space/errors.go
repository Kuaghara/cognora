package space

import "github.com/Kuaghara/cognora/business-api/internal/apperr"

var (
	// ErrNotFound 表示学习空间不存在或不属于当前用户。
	ErrNotFound = apperr.NotFound("学习空间不存在")
	// ErrNoActive 表示当前用户尚无激活的学习空间（4091）。
	ErrNoActive = apperr.ErrNoActiveSpace
	// ErrFeatureNotFound 表示请求的小功能数据不存在。
	ErrFeatureNotFound = apperr.NotFound("功能数据不存在")
)
