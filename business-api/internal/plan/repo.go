package plan

import (
	"context"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/space"
)

// SpaceResolver 抽象激活空间归属解析，避免直接耦合空间存储细节。
type SpaceResolver interface {
	ResolveSpace(ctx context.Context, actorPublicID, spacePublicID string) (space.ResolvedSpace, error)
}

// Repository 定义 study_plans 与 plan_tasks 持久化访问契约。
type Repository interface {
	CreatePlan(ctx context.Context, item Plan) (Plan, error)
	InsertTasksBatch(ctx context.Context, tasks []Task) error
	GetPlan(ctx context.Context, userID, spaceID uint64, publicID string) (Plan, error)
	ListWeekTasks(ctx context.Context, userID, spaceID uint64, start, end time.Time) ([]Task, error)
	QueryPlans(
		ctx context.Context,
		userID, spaceID uint64,
		start, end *time.Time,
		statuses []Status,
		limit int,
	) ([]Plan, error)
	UpdatePlan(ctx context.Context, item Plan) error
	SoftDeletePlanTasks(ctx context.Context, userID, spaceID, planID uint64, at time.Time) error
	SoftDeletePlan(ctx context.Context, userID, spaceID, planID uint64, at time.Time) error
	ResolveTaskPlan(ctx context.Context, userID, spaceID uint64, taskPublicID string) (string, error)
	UpdateTaskStatus(
		ctx context.Context,
		userID, spaceID, planID uint64,
		taskPublicID string,
		completed bool,
		status Status,
		at time.Time,
	) (Task, error)
	SoftDeleteTask(
		ctx context.Context,
		userID, spaceID, planID uint64,
		taskPublicID string,
		at time.Time,
	) error
}
