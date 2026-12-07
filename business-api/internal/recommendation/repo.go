package recommendation

import (
	"context"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
)

// SpaceResolver 解析用户当前激活学习空间的 publicId（由 composition 注入，禁止横向依赖 space）。
type SpaceResolver interface {
	ResolveActiveSpace(ctx context.Context, userID string) (string, error)
}

// AIGenerator 抽象 ai-service 推荐生成接口，*ai.Client 与 *aifake.Fake 均直接实现。
type AIGenerator interface {
	GenerateRecommendations(ctx context.Context, req ai.RecommendReq) (ai.RecommendResp, error)
}

// Repository 定义推荐题持久化操作接口。
type Repository interface {
	List(ctx context.Context, userID, spaceID string, limit int) ([]Item, error)
	Delete(ctx context.Context, userID, spaceID, publicID string) error
	SaveBatch(ctx context.Context, userID, spaceID string, items []Item, capLimit int) ([]Item, error)
}
