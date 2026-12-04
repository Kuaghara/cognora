package wrongbook

import (
	"context"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
)

// SpaceResolver 由启动装配层注入，用于获取用户当前激活学习空间的 publicId。
type SpaceResolver interface {
	ResolveActiveSpace(ctx context.Context, userPublicID string) (string, error)
}

// AIProvider 抽象 F07 OCR 题干纠错所需的最小 ai.Service 子集。
type AIProvider interface {
	CorrectText(ctx context.Context, req ai.CorrectTextReq) (ai.CorrectTextResp, error)
}

// Repository 定义 wrong_book 与 knowledge_tags 的单库持久化契约。
type Repository interface {
	// List 按当前空间与可选知识点分页查询未删除错题，并返回总数。
	List(
		ctx context.Context,
		userID, spaceID string,
		tag string,
		sort SortBy,
		limit, offset int,
	) ([]Entry, int64, error)

	// Get 按用户与激活空间查询单条未删除错题。
	Get(ctx context.Context, userID, spaceID, publicID string) (Entry, error)

	// AddOrMerge 在单事务内按 (user_id, item_id) 去重合并（递增 error_count）、生成 0012_0013 publicId
	// 并同步 upsert knowledge_tags.wrong_count。
	AddOrMerge(ctx context.Context, userID, spaceID string, item Entry) (Entry, error)

	// Update 更新错题标签、优先级与备注。
	Update(ctx context.Context, userID, spaceID string, item Entry) (Entry, error)

	// SoftDelete 软删除指定错题。
	SoftDelete(ctx context.Context, userID, spaceID, publicID string, now time.Time) error

	// CorrectBySource 按 source_record_id 将纠错后题干写回当前空间错题。
	CorrectBySource(ctx context.Context, userID, spaceID, sourceID, corrected string) (bool, error)

	// ListTags 查询用户全部知识点与掌握度列表（显式 LIMIT）。
	ListTags(ctx context.Context, userID string, limit int) ([]KnowledgeTag, error)
}
