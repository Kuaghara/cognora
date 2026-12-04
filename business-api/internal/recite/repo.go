package recite

import (
	"context"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
)

// SpaceResolver 由启动装配层注入，用于获取用户当前激活学习空间的 publicId。
type SpaceResolver interface {
	ResolveActiveSpace(ctx context.Context, userPublicID string) (string, error)
}

// TicketStore 抽象消费一次性 WS 票据所需的最小 Redis 接口（内部使用原子 GETDEL）。
type TicketStore interface {
	ConsumeWSTicket(ctx context.Context, hash string) (redis.WSTicket, error)
}

// AIProvider 抽象背诵所需的最小 ai.Service 子集（流式/一元 ASR 与 85..95 语义复核）。
type AIProvider interface {
	OpenASRStream(ctx context.Context) (ai.ASRStreamClient, error)
	TranscribeASR(ctx context.Context, req ai.ASRReq) (ai.ASRResp, error)
	ReciteReview(ctx context.Context, req ai.ReciteReviewReq, onEvent func(ai.FeatureEvent) error) error
}

// Repository 定义 recite_articles、recite_check_* 与 recite_records 的持久化契约。
type Repository interface {
	// ListArticles 分页查询当前激活空间下未软删除的背诵文章。
	ListArticles(ctx context.Context, userID, spaceID string, limit, offset int) ([]Article, int64, error)
	// GetArticle 按用户与激活空间查询单篇未软删除的背诵文章。
	GetArticle(ctx context.Context, userID, spaceID, publicID string) (Article, error)
	// CreateArticle 创建归属当前用户与激活空间的背诵文章。
	CreateArticle(ctx context.Context, art Article) (Article, error)
	// UpdateArticle 更新背诵文章标题与正文。
	UpdateArticle(ctx context.Context, art Article) (Article, error)
	// SoftDeleteArticle 软删除背诵文章，保留历史背诵记录完整。
	SoftDeleteArticle(ctx context.Context, userID, spaceID, publicID string, now time.Time) error

	// CreateSession 创建持久化背诵检查会话（快照文章标题与正文）。
	CreateSession(ctx context.Context, userID, spaceID string, sess CheckSession) (CheckSession, error)
	// GetSession 读取背诵检查会话及其关联转写与结果。
	GetSession(ctx context.Context, userID, spaceID, sessionID string) (StoredSession, error)
	// SaveTranscript 在 ACTIVE 会话有效期内保存或覆盖最新 ASR 转写文本。
	SaveTranscript(ctx context.Context, userID, spaceID, sessionID string, asr ASRResult, now time.Time) error
	// ClaimFinish 行锁校验会话并原子切至 FINISHING，返回快照与转写（若已 FINISHED 直接返回）。
	ClaimFinish(ctx context.Context, userID, spaceID, sessionID string, now time.Time) (StoredSession, bool, error)
	// SaveResult 在单事务内写入 recite_check_results 并将状态推进至 FINISHED。
	SaveResult(ctx context.Context, userID, spaceID, sessionID string, res CheckResult) error
	// ReleaseFinish 在结算中断时将 FINISHING 回退为 ACTIVE。
	ReleaseFinish(ctx context.Context, userID, spaceID, sessionID string) error
	// ConfirmSession 在单事务内校验幂等键哈希、写入 recite_records 并置会话 CONFIRMED。
	ConfirmSession(ctx context.Context, userID, spaceID string, rec Record, now time.Time) (Record, error)
	// CancelSession 取消 ACTIVE 或 FINISHED 状态的背诵检查会话。
	CancelSession(ctx context.Context, userID, spaceID, sessionID string, now time.Time) error
}
