package auth

import (
	"errors"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

// 包内状态信号（仅在存储与服务内部流转）。
var errTokenReplayed = errors.New("refresh token replayed")

var (
	// ErrInvalidCreds 表示用户名或密码无效（对外统一遮蔽，防枚举账号）。
	ErrInvalidCreds = apperr.Unauthenticated("用户名或密码错误")
	// ErrTokenReplayed 表示检测到刷新令牌重放或家族已撤销（4011）。
	ErrTokenReplayed = apperr.ErrTokenReplayed
)
