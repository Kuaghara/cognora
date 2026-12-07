package space

import (
	"context"
	"encoding/json"
	"time"
)

// Repository 定义学习空间及其配置、人设、小功能数据与精选资料的持久化接口。
type Repository interface {
	ListByUser(ctx context.Context, userID uint64) ([]Space, error)
	FindActive(ctx context.Context, userID uint64) (Space, error)
	FindByPublicID(ctx context.Context, userID uint64, publicID string, forUpdate bool) (Space, error)
	DeactivateAll(ctx context.Context, userID uint64, at time.Time) error
	Create(ctx context.Context, item Space) (Space, error)
	Update(ctx context.Context, item Space) error
	SoftDelete(ctx context.Context, userID, spaceID uint64, at time.Time) error
	SetActive(ctx context.Context, userID, spaceID uint64, at time.Time) error

	GetPersona(ctx context.Context, userID, spaceID uint64) (AssistantPersona, bool, error)
	UpsertPersona(ctx context.Context, item AssistantPersona) error

	GetWorkspace(ctx context.Context, userID, spaceID uint64) ([]string, time.Time, bool, error)
	UpsertWorkspace(ctx context.Context, userID, spaceID uint64, features []string, at time.Time) error

	GetFeatureData(ctx context.Context, userID, spaceID uint64, code string) (FeatureData, error)
	CountFeatureData(ctx context.Context, userID, spaceID uint64) (int, error)
	UpsertFeatureData(
		ctx context.Context,
		userID, spaceID uint64,
		code string,
		payload json.RawMessage,
		at time.Time,
	) error
	DeleteFeatureData(ctx context.Context, userID, spaceID uint64, code string) error

	ListCurated(ctx context.Context, spaceID uint64, spacePublicID string) ([]CuratedItem, error)
	ListCuratedFallback(ctx context.Context, userID uint64, tpl, targetSpacePublicID string) ([]CuratedItem, error)
}
