package reading

import (
	"context"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// SpaceResolver 解析用户当前激活学习空间 publicId（由 composition 注入）。
type SpaceResolver interface {
	ResolveActiveSpace(ctx context.Context, userID string) (string, error)
}

// QuickAIClient 抽象 ai-service 无状态快捷阅读流接口，*ai.Client 与 *aifake.Fake 均直接实现。
type QuickAIClient interface {
	QuickReaderChat(
		ctx context.Context,
		req ai.QuickReaderReq,
		onEvent func(ai.HarnessEvent) error,
	) error
}

// Repository 定义阅读资料、有序章节与阅读进度的持久化操作。
type Repository interface {
	SyncCurated(ctx context.Context, userID, spaceID string) error
	ListPage(ctx context.Context, userID, spaceID string, page, size int) (cognorautil.Page[Material], error)
	GetMaterial(ctx context.Context, userID, spaceID, materialID string) (Material, error)
	GetSections(ctx context.Context, userID, spaceID, materialID string) (Material, []Section, float64, error)
	GetProgress(ctx context.Context, userID, spaceID, materialID string) (Progress, error)
	SaveProgress(
		ctx context.Context,
		userID, spaceID, materialID string,
		sec Section,
		percent float64,
	) (Material, error)
}
