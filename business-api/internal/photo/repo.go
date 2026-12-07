package photo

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

// TxRunner 抽象单库本地事务边界，由 *database.DB 直接满足。
type TxRunner interface {
	InTx(ctx context.Context, fn func(context.Context) error) error
}

// RefStore 抽象拍照 30m 临时参考解所需的最小 Redis 接口，由 *redis.Client 与 redisfake 满足。
type RefStore interface {
	SetPhotoRef(ctx context.Context, sessionID string, ref redis.PhotoRef) error
	GetPhotoRef(ctx context.Context, sessionID string) (redis.PhotoRef, error)
	DelPhotoRef(ctx context.Context, sessionID string) error
}

// AIProvider 抽象拍照 OCR、解题与判题所需的最小 ai.Service 子集。
type AIProvider interface {
	RecognizeOCR(ctx context.Context, req ai.OCRReq) (ai.OCRResp, error)
	PhotoSolve(ctx context.Context, req ai.PhotoSolveReq, onEvent func(ai.FeatureEvent) error) error
	PhotoJudge(ctx context.Context, req ai.PhotoJudgeReq, onEvent func(ai.FeatureEvent) error) error
}

// Repository 定义 problem_records 与 photo_judge_sessions 的持久化契约。
type Repository interface {
	// CreateSolved 在单事务内写入 SOLVE 题记录与 SOLVED 判题会话。
	CreateSolved(
		ctx context.Context,
		rec ProblemRecord,
		sess JudgeSession,
	) (ProblemRecord, JudgeSession, error)

	// ClaimSession 行锁校验会话归属、状态与有效期，将 SOLVED 原子转为 JUDGING。
	ClaimSession(
		ctx context.Context,
		userID, spaceID, sessionID string,
		now time.Time,
	) (JudgeSession, ProblemRecord, error)

	// CompleteJudge 在单事务内更新题记录为 JUDGE 并标记判题会话 COMPLETED。
	CompleteJudge(
		ctx context.Context,
		userID, spaceID, sessionID string,
		rec ProblemRecord,
	) (ProblemRecord, error)

	// ReleaseSession 在上游瞬时失败或参考解失效时恢复/终止 JUDGING 会话状态。
	ReleaseSession(
		ctx context.Context,
		userID, spaceID, sessionID string,
		status SessionStatus,
	) error

	// GetRecord 按用户与激活空间查询单条题记录，跨用户/跨空间统一返回 ErrNotFound。
	GetRecord(ctx context.Context, userID, spaceID, publicID string) (ProblemRecord, error)

	// ListRecords 分页查询当前空间题记录并返回总数。
	ListRecords(
		ctx context.Context,
		userID, spaceID string,
		limit, offset int,
	) ([]ProblemRecord, int64, error)
}
