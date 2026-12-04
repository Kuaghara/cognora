package auth

import (
	"context"
	"time"
)

// Repository 定义 refresh_tokens 表的持久化与行锁轮换边界。
type Repository interface {
	CreateToken(ctx context.Context, tok RefreshToken) (RefreshToken, error)
	LockTokenByHash(ctx context.Context, tokenHash string) (RefreshToken, error)
	MarkRotated(ctx context.Context, oldID, newID uint64, at time.Time) error
	RevokeFamily(ctx context.Context, familyID string, at time.Time) error
	RevokeAllTokens(ctx context.Context, userID uint64, at time.Time) error
}

// SpaceResolver 是供 WS 票据签发检查用户当前激活空间的窄依赖接口。
type SpaceResolver interface {
	ResolveActiveSpaceID(ctx context.Context, actorPublicID string) (string, error)
}
