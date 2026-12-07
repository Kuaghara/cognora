package user

import "github.com/Kuaghara/cognora/business-api/internal/apperr"

var (
	// ErrNotFound 表示用户不存在或已软删除。
	ErrNotFound = apperr.NotFound("用户不存在")
	// ErrUsernameTaken 表示规范化用户名已被其他账号占用。
	ErrUsernameTaken = apperr.Invalid("用户名已被占用")
)
