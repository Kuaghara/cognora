// Package tool 实现 Python -> Go 反向 gRPC BusinessToolService 的 7 个白名单业务工具分发与权限预检。
// 严格仅开放 3 个只读查询与 4 个低风险可逆 AUTO 写工具，高风险审批写入（plan_create/plan_delete_confirm）严禁注册于此。
package tool

import (
	"context"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/plan"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation"
	"github.com/Kuaghara/cognora/business-api/internal/report"
	"github.com/Kuaghara/cognora/business-api/internal/space"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook"
)

// 反向工具白名单常量（与 docs/03 §6.3 和 ai-service/app/assistant/tools.py 严格 1:1 对齐）。
const (
	ToolPlanQuery        = "plan_query"
	ToolWrongBookQuery   = "wrongbook_query"
	ToolReportQuery      = "report_query"
	ToolPlanUpdate       = "plan_update"
	ToolTargetDateUpdate = "target_date_update"
	ToolReciteCreate     = "recite_article_create"
	ToolRecommendGen     = "recommendation_generate"
)

var allowedTools = map[string]bool{
	ToolPlanQuery:        true,
	ToolWrongBookQuery:   true,
	ToolReportQuery:      true,
	ToolPlanUpdate:       true,
	ToolTargetDateUpdate: true,
	ToolReciteCreate:     true,
	ToolRecommendGen:     true,
}

// IsPermitted 判断工具名是否属于允许暴露给反向 gRPC 的 7 个工具之一。
func IsPermitted(name string) bool {
	return allowedTools[name]
}

// Command 表示与传输层解耦的反向工具执行命令（由 composition 适配 grpctransport.ToolCommand）。
type Command struct {
	RequestID      string
	RunID          string
	UserID         string
	SpaceID        string
	ToolName       string
	ArgumentsJSON  string
	IdempotencyKey string
	ArgumentsHash  string
}

// Outcome 表示工具执行结果；业务规则拒绝以 IsError=true 返回给模型自纠，不触发 gRPC 传输错。
type Outcome struct {
	ResultJSON   string
	IsError      bool
	ErrorCode    string
	ErrorMessage string
}

// SpacePort 抽象工具层所需的空间归属校验与目标日期修改能力。
type SpacePort interface {
	ResolveSpace(ctx context.Context, actorPublicID, spacePublicID string) (space.ResolvedSpace, error)
	UpdateTargetDate(
		ctx context.Context,
		actorPublicID, spacePublicID string,
		targetDate *time.Time,
	) (space.Space, error)
}

// PlanPort 抽象 plan_query 与 plan_update 所需的计划域方法。
type PlanPort interface {
	QueryPlans(ctx context.Context, actorPublicID string, filter plan.QueryFilter) ([]plan.Plan, error)
	UpdatePlan(ctx context.Context, actorPublicID, planPublicID string, in plan.UpdateInput) (plan.Plan, error)
}

// WrongBookPort 抽象 wrongbook_query 所需的错题查询方法。
type WrongBookPort interface {
	QueryWrongBook(ctx context.Context, actorID string, q wrongbook.ToolQuery) ([]wrongbook.Entry, error)
}

// ReportPort 抽象 report_query 所需的近 7 天周报聚合方法。
type ReportPort interface {
	QueryWeeklyReport(
		ctx context.Context,
		userID, spaceID string,
		opts report.QueryOpts,
	) (report.WeeklyReport, error)
}

// RecitePort 抽象 recite_article_create 所需的背诵文章新建方法。
type RecitePort interface {
	CreateArticle(ctx context.Context, actorID string, in recite.CreateArticleIn) (recite.Article, error)
}

// RecommendPort 抽象 recommendation_generate 所需的空间推荐生成方法。
type RecommendPort interface {
	GenerateForSpace(
		ctx context.Context,
		userID, spaceID string,
		input recommendation.GenerateInput,
	) (recommendation.GenerateResult, error)
}
