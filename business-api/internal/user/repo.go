package user

import (
	"context"
	"time"
)

// Repository 定义用户域持久化接口，供 MySQL 实现与 userfake 共同满足。
type Repository interface {
	Create(ctx context.Context, account User) (User, error)
	FindByID(ctx context.Context, id uint64) (User, error)
	FindByPublicID(ctx context.Context, publicID string) (User, error)
	FindByUsername(ctx context.Context, username string) (User, error)
	UpdateProfile(ctx context.Context, id uint64, patch Patch, at time.Time) (User, error)
	UpdatePassword(ctx context.Context, id uint64, passwordHash string, at time.Time) error
}
