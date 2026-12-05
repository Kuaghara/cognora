// Package redis 唯一持有 go-redis 客户端并封装全站 6 类带 TTL 的缓存、票据、限流与防重场景。
package redis

import (
	"context"
	"time"
)

// RateBucket 标识成本限流的业务桶。
type RateBucket string

const (
	// BucketAI 表示通用大模型对话与生成限流桶。
	BucketAI RateBucket = "ai"
	// BucketOCR 表示拍照与 OCR 推理限流桶。
	BucketOCR RateBucket = "ocr"
	// BucketASR 表示背诵语音 ASR 限流桶。
	BucketASR RateBucket = "asr"
)

// Valid 校验限流桶是否合法。
func (b RateBucket) Valid() bool {
	return b == BucketAI || b == BucketOCR || b == BucketASR
}

// WSTicket 表示一次性的 WebSocket 鉴权票据载荷（60s TTL，GETDEL 原子消费）。
type WSTicket struct {
	UserID     string `json:"userId"`
	SpaceID    string `json:"spaceId"`
	Purpose    string `json:"purpose"`
	ResourceID string `json:"resourceId,omitempty"`
}

// PhotoRef 表示拍照解题生成的 30 分钟临时参考解，仅用于第二步判题。
type PhotoRef struct {
	ProblemRecordID   string   `json:"problemRecordId"`
	JudgeSessionID    string   `json:"judgeSessionId"`
	QuestionText      string   `json:"questionText"`
	ReferenceAnswer   string   `json:"referenceAnswer"`
	ReferenceAnalysis string   `json:"referenceAnalysis"`
	KnowledgeTags     []string `json:"knowledgeTags"`
	ResultSource      string   `json:"resultSource"`
}

// ConvMsg 表示对话上下文缓存中的单条精简消息。
type ConvMsg struct {
	Role    string `json:"role"`
	Content string `json:"content"`
}

// ConvCtx 表示活跃对话的 Cache-Aside 上下文热缓存（30-60m TTL）。
type ConvCtx struct {
	ConversationID string    `json:"conversationId"`
	Summary        string    `json:"summary"`
	AssistantName  string    `json:"assistantName"`
	AssistantBio   string    `json:"assistantBio"`
	RecentMessages []ConvMsg `json:"recentMessages"`
}

// UserSpaceCache 表示用户当前激活空间与助教人设的热缓存（15-30m TTL）。
type UserSpaceCache struct {
	UserID          uint64 `json:"userId,omitempty"`
	SpaceID         uint64 `json:"spaceId,omitempty"`
	SpacePublicID   string `json:"spacePublicId"`
	Name            string `json:"name"`
	Description     string `json:"description,omitempty"`
	TemplateType    string `json:"templateType"`
	Goal            string `json:"goal"`
	TargetDate      string `json:"targetDate"`
	CreatedAt       string `json:"createdAt,omitempty"`
	UpdatedAt       string `json:"updatedAt,omitempty"`
	AssistantName   string `json:"assistantName"`
	AssistantAvatar string `json:"assistantAvatar"`
	AssistantBio    string `json:"assistantBio"`
}

// Store 定义全站 6 类 Redis 场景的最小契约，便于业务与中间件在单测中切换为 redisfake。
type Store interface {
	Ping(ctx context.Context) error
	Close() error

	IssueWSTicket(ctx context.Context, hash string, payload WSTicket) error
	ConsumeWSTicket(ctx context.Context, hash string) (WSTicket, error)

	SetPhotoRef(ctx context.Context, sessionID string, ref PhotoRef) error
	GetPhotoRef(ctx context.Context, sessionID string) (PhotoRef, error)
	DelPhotoRef(ctx context.Context, sessionID string) error

	AcquireDedup(ctx context.Context, userID, key, token string) (bool, error)
	ReleaseDedup(ctx context.Context, userID, key, token string) (bool, error)

	GetConvCtx(ctx context.Context, convID string) (ConvCtx, bool, error)
	SetConvCtx(ctx context.Context, convID string, val ConvCtx) error
	DelConvCtx(ctx context.Context, convID string) error

	GetUserSpace(ctx context.Context, userID string) (UserSpaceCache, bool, error)
	SetUserSpace(ctx context.Context, userID string, val UserSpaceCache) error
	DelUserSpace(ctx context.Context, userID string) error

	AllowRate(
		ctx context.Context,
		bucket RateBucket,
		userID string,
		winName string,
		limit int,
		window time.Duration,
	) (bool, int64, error)
}
