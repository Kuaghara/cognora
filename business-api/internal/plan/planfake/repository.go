// Package planfake provides a concurrency-safe in-memory plan.Repository.
package planfake

import (
	"context"
	"sync"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/plan"
)

type planKey struct {
	userID   string
	spaceID  string
	publicID string
}

// Repository is a concurrency-safe in-memory plan repository for service tests.
type Repository struct {
	mu           sync.RWMutex
	activeSpaces map[string]string
	plans        map[planKey]plan.Plan
}

// NewRepository creates an empty fake repository.
func NewRepository() *Repository {
	return &Repository{
		activeSpaces: make(map[string]string),
		plans:        make(map[planKey]plan.Plan),
	}
}

// SetActiveSpace controls which space ResolveActiveSpaceID returns for a user.
func (r *Repository) SetActiveSpace(actorUserID, spaceID string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.activeSpaces[actorUserID] = spaceID
}

func (r *Repository) ResolveActiveSpaceID(_ context.Context, actorUserID string) (string, error) {
	if actorUserID == "" {
		return "", plan.ErrInvalidActorID
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	spaceID, ok := r.activeSpaces[actorUserID]
	if !ok || spaceID == "" {
		return "", plan.ErrNoActiveSpace
	}
	return spaceID, nil
}

func (r *Repository) CreatePlan(
	_ context.Context,
	actorUserID, spaceID string,
	item plan.Plan,
) (plan.Plan, error) {
	if actorUserID == "" {
		return plan.Plan{}, plan.ErrInvalidActorID
	}
	if spaceID == "" {
		return plan.Plan{}, plan.ErrInvalidSpaceID
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.activeSpaces[actorUserID] != spaceID {
		return plan.Plan{}, plan.ErrPlanNotFound
	}
	if item.UserID != actorUserID || item.SpaceID != spaceID {
		return plan.Plan{}, plan.ErrPlanNotFound
	}
	for existingKey := range r.plans {
		if existingKey.publicID == item.PublicID {
			return plan.Plan{}, plan.ErrPlanConflict
		}
	}
	r.plans[planKey{userID: actorUserID, spaceID: spaceID, publicID: item.PublicID}] = clonePlan(item)
	return clonePlan(item), nil
}

func (r *Repository) ListWeekPlans(
	_ context.Context,
	actorUserID, spaceID string,
	weekStart, weekEnd time.Time,
) ([]plan.Plan, error) {
	if actorUserID == "" {
		return nil, plan.ErrInvalidActorID
	}
	if spaceID == "" {
		return nil, plan.ErrInvalidSpaceID
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	if r.activeSpaces[actorUserID] != spaceID {
		return nil, plan.ErrPlanNotFound
	}
	result := make([]plan.Plan, 0)
	for key, item := range r.plans {
		if key.userID != actorUserID || key.spaceID != spaceID || item.IsDeleted {
			continue
		}
		if item.EndDate.Before(weekStart) || item.StartDate.After(weekEnd) {
			continue
		}
		result = append(result, clonePlan(item))
	}
	return result, nil
}

func (r *Repository) GetPlan(
	_ context.Context,
	actorUserID, spaceID, planPublicID string,
) (plan.Plan, error) {
	if actorUserID == "" {
		return plan.Plan{}, plan.ErrInvalidActorID
	}
	if spaceID == "" {
		return plan.Plan{}, plan.ErrInvalidSpaceID
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	if r.activeSpaces[actorUserID] != spaceID {
		return plan.Plan{}, plan.ErrPlanNotFound
	}
	item, ok := r.plans[planKey{userID: actorUserID, spaceID: spaceID, publicID: planPublicID}]
	if !ok || item.IsDeleted {
		return plan.Plan{}, plan.ErrPlanNotFound
	}
	return clonePlan(item), nil
}

func (r *Repository) UpdatePlan(
	_ context.Context,
	actorUserID, spaceID string,
	item plan.Plan,
	replaceTasks bool,
) (plan.Plan, error) {
	if actorUserID == "" {
		return plan.Plan{}, plan.ErrInvalidActorID
	}
	if spaceID == "" {
		return plan.Plan{}, plan.ErrInvalidSpaceID
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.activeSpaces[actorUserID] != spaceID {
		return plan.Plan{}, plan.ErrPlanNotFound
	}
	key := planKey{userID: actorUserID, spaceID: spaceID, publicID: item.PublicID}
	current, ok := r.plans[key]
	if !ok || current.IsDeleted || item.UserID != actorUserID || item.SpaceID != spaceID {
		return plan.Plan{}, plan.ErrPlanNotFound
	}
	if !replaceTasks {
		item.Tasks = append([]plan.Task(nil), current.Tasks...)
	}
	stored := clonePlan(item)
	r.plans[key] = stored
	return clonePlan(stored), nil
}

func (r *Repository) SoftDeletePlan(
	_ context.Context,
	actorUserID, spaceID, planPublicID string,
	deletedAt time.Time,
) error {
	if actorUserID == "" {
		return plan.ErrInvalidActorID
	}
	if spaceID == "" {
		return plan.ErrInvalidSpaceID
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.activeSpaces[actorUserID] != spaceID {
		return plan.ErrPlanNotFound
	}
	key := planKey{userID: actorUserID, spaceID: spaceID, publicID: planPublicID}
	item, ok := r.plans[key]
	if !ok || item.IsDeleted {
		return plan.ErrPlanNotFound
	}
	item.IsDeleted = true
	item.UpdatedAt = deletedAt
	r.plans[key] = item
	return nil
}

func clonePlan(item plan.Plan) plan.Plan {
	item.Tasks = append([]plan.Task(nil), item.Tasks...)
	return item
}
