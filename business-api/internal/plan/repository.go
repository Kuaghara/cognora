package plan

import (
	"context"
	"time"
)

// Repository persists plans and daily tasks.
//
// Every operation that reads or mutates a plan must scope by actor user public
// ID, active space public ID, and plan public ID. Missing, deleted, cross-user,
// cross-space, and inactive-space records must all return ErrPlanNotFound.
type Repository interface {
	// ResolveActiveSpaceID returns the actor's active, non-deleted space.
	ResolveActiveSpaceID(ctx context.Context, actorUserID string) (string, error)

	// CreatePlan persists the plan and its initial task set atomically.
	CreatePlan(ctx context.Context, actorUserID, spaceID string, item Plan) (Plan, error)

	// ListWeekPlans returns every non-deleted plan whose inclusive date range
	// overlaps [weekStart, weekEnd]. Each returned plan includes all of its
	// tasks so callers can derive completion status before filtering.
	ListWeekPlans(
		ctx context.Context,
		actorUserID, spaceID string,
		weekStart, weekEnd time.Time,
	) ([]Plan, error)

	// GetPlan returns one plan and all of its tasks.
	GetPlan(ctx context.Context, actorUserID, spaceID, planPublicID string) (Plan, error)

	// UpdatePlan updates the plan metadata and, when replaceTasks is true,
	// atomically replaces the complete task set.
	UpdatePlan(
		ctx context.Context,
		actorUserID, spaceID string,
		item Plan,
		replaceTasks bool,
	) (Plan, error)

	// SoftDeletePlan marks a plan deleted without removing its tasks.
	SoftDeletePlan(
		ctx context.Context,
		actorUserID, spaceID, planPublicID string,
		deletedAt time.Time,
	) error
}
