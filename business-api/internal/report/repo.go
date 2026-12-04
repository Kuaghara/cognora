package report

import (
	"context"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
)

// SpaceResolver 解析用户当前激活学习空间 publicId（由 composition 注入）。
type SpaceResolver interface {
	ResolveActiveSpace(ctx context.Context, userID string) (string, error)
}

// AIStreamer 抽象周报解读与一次性文本流所需的 ai-service 流式能力。
type AIStreamer interface {
	InterpretReport(
		ctx context.Context,
		reqID, reportJSON string,
		onEvent func(ai.HarnessEvent) error,
	) error
	QuickReaderChat(
		ctx context.Context,
		req ai.QuickReaderReq,
		onEvent func(ai.HarnessEvent) error,
	) error
}

// Window 描述按 CST 口径对齐的 7 天聚合时间区间。
type Window struct {
	StartCST  time.Time
	EndCST    time.Time
	StartUTC  time.Time
	EndUTC    time.Time
	StartDate string
	EndDate   string
}

// Repository 定义基于单库 MySQL 的实时 7 天周报只读聚合仓储接口。
type Repository interface {
	AggregateWeekly(
		ctx context.Context,
		userID, spaceID string,
		win Window,
		tagFilter string,
	) (WeeklyReport, error)
}
