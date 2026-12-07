// Package spacefake provides an in-memory Repository for space-service tests.
package spacefake

import (
	"context"
	"fmt"
	"sort"
	"sync"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/space"
)

type userSpaceKey struct {
	userID  string
	spaceID string
}

type featureKey struct {
	userID      string
	spaceID     string
	featureCode string
}

// Repository is a concurrency-safe in-memory space.Repository.
type Repository struct {
	mu                  sync.RWMutex
	spaces              map[string]space.Space
	personas            map[userSpaceKey]space.AssistantPersona
	workspaceConfigs    map[userSpaceKey]space.WorkspaceConfig
	features            map[featureKey]space.FeatureData
	nextActivateFailure error
}

// NewRepository creates an empty fake repository.
func NewRepository() *Repository {
	return &Repository{
		spaces:           make(map[string]space.Space),
		personas:         make(map[userSpaceKey]space.AssistantPersona),
		workspaceConfigs: make(map[userSpaceKey]space.WorkspaceConfig),
		features:         make(map[featureKey]space.FeatureData),
	}
}

// FailNextActivation injects a failure after the fake has computed the complete
// activation transaction but before it commits. The next activation consumes it.
func (r *Repository) FailNextActivation(err error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.nextActivateFailure = err
}

func (r *Repository) ListSpaces(_ context.Context, actorUserID string) ([]space.Space, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return nil, err
	}
	r.mu.RLock()
	defer r.mu.RUnlock()

	result := make([]space.Space, 0)
	for _, item := range r.spaces {
		if item.UserID == actor && !item.IsDeleted {
			result = append(result, cloneSpace(item))
		}
	}
	sort.SliceStable(result, func(i, j int) bool {
		if result[i].UpdatedAt.Equal(result[j].UpdatedAt) {
			return result[i].ID < result[j].ID
		}
		return result[i].UpdatedAt.After(result[j].UpdatedAt)
	})
	return result, nil
}

func (r *Repository) GetSpace(_ context.Context, actorUserID, spaceID string) (space.Space, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return space.Space{}, err
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	item, err := r.accessibleSpaceLocked(actor, spaceID)
	if err != nil {
		return space.Space{}, err
	}
	return cloneSpace(item), nil
}

func (r *Repository) GetCurrentSpace(_ context.Context, actorUserID string) (space.Space, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return space.Space{}, err
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	for _, item := range r.spaces {
		if item.UserID == actor && !item.IsDeleted && item.IsActive {
			return cloneSpace(item), nil
		}
	}
	return space.Space{}, space.ErrNoActiveSpace
}

func (r *Repository) CreateAndActivateSpace(
	_ context.Context,
	actorUserID string,
	item space.Space,
) (space.Space, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return space.Space{}, err
	}
	if item.UserID != actor || item.IsDeleted {
		return space.Space{}, space.ErrSpaceNotFound
	}
	if item.ID == "" {
		return space.Space{}, space.ErrInvalidSpaceID
	}

	r.mu.Lock()
	defer r.mu.Unlock()
	if _, exists := r.spaces[item.ID]; exists {
		return space.Space{}, space.ErrSpaceConflict
	}

	for id, existing := range r.spaces {
		if existing.UserID == actor && !existing.IsDeleted && existing.IsActive {
			existing.IsActive = false
			existing.UpdatedAt = item.UpdatedAt
			r.spaces[id] = existing
		}
	}
	stored := cloneSpace(item)
	stored.IsActive = true
	stored.IsDeleted = false
	r.spaces[stored.ID] = stored
	return cloneSpace(stored), nil
}

func (r *Repository) UpdateSpace(
	_ context.Context,
	actorUserID string,
	item space.Space,
) (space.Space, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return space.Space{}, err
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	current, err := r.accessibleSpaceLocked(actor, item.ID)
	if err != nil {
		return space.Space{}, err
	}

	item.ID = current.ID
	item.UserID = actor
	item.IsActive = current.IsActive
	item.IsDeleted = current.IsDeleted
	item.CreatedAt = current.CreatedAt
	item.TargetDate = cloneDate(item.TargetDate)
	r.spaces[item.ID] = item
	return cloneSpace(item), nil
}

func (r *Repository) SoftDeleteSpace(
	_ context.Context,
	actorUserID, spaceID string,
	deletedAt time.Time,
) error {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return err
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	item, err := r.accessibleSpaceLocked(actor, spaceID)
	if err != nil {
		return err
	}
	item.IsDeleted = true
	item.IsActive = false
	item.UpdatedAt = deletedAt
	r.spaces[item.ID] = item
	return nil
}

func (r *Repository) ActivateSpace(
	_ context.Context,
	actorUserID, spaceID string,
	activatedAt time.Time,
) (space.Space, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return space.Space{}, err
	}
	r.mu.Lock()
	defer r.mu.Unlock()

	target, err := r.accessibleSpaceLocked(actor, spaceID)
	if err != nil {
		return space.Space{}, err
	}

	candidate := make(map[string]space.Space)
	for id, item := range r.spaces {
		if item.UserID == actor && !item.IsDeleted && item.IsActive {
			item.IsActive = false
			item.UpdatedAt = activatedAt
			candidate[id] = item
		}
	}
	target.IsActive = true
	target.UpdatedAt = activatedAt
	candidate[target.ID] = target

	if r.nextActivateFailure != nil {
		failure := r.nextActivateFailure
		r.nextActivateFailure = nil
		return space.Space{}, failure
	}
	for id, item := range candidate {
		r.spaces[id] = item
	}
	return cloneSpace(target), nil
}

func (r *Repository) GetAssistantPersona(
	_ context.Context,
	actorUserID, spaceID string,
) (space.AssistantPersona, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return space.AssistantPersona{}, err
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	if _, err := r.accessibleSpaceLocked(actor, spaceID); err != nil {
		return space.AssistantPersona{}, err
	}
	persona, ok := r.personas[userSpaceKey{userID: actor, spaceID: spaceID}]
	if !ok {
		return space.AssistantPersona{}, space.ErrAssistantPersonaNotFound
	}
	return persona, nil
}

func (r *Repository) UpsertAssistantPersona(
	_ context.Context,
	actorUserID string,
	persona space.AssistantPersona,
) error {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return err
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, err := r.accessibleSpaceLocked(actor, persona.SpaceID); err != nil {
		return err
	}
	persona.UserID = actor
	r.personas[userSpaceKey{userID: actor, spaceID: persona.SpaceID}] = persona
	return nil
}

func (r *Repository) GetWorkspaceConfig(
	_ context.Context,
	actorUserID, spaceID string,
) (space.WorkspaceConfig, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return space.WorkspaceConfig{}, err
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	if _, err := r.accessibleSpaceLocked(actor, spaceID); err != nil {
		return space.WorkspaceConfig{}, err
	}
	config, ok := r.workspaceConfigs[userSpaceKey{userID: actor, spaceID: spaceID}]
	if !ok {
		return space.WorkspaceConfig{}, space.ErrWorkspaceConfigNotFound
	}
	return cloneWorkspaceConfig(config), nil
}

func (r *Repository) UpsertWorkspaceConfig(
	_ context.Context,
	actorUserID string,
	config space.WorkspaceConfig,
) error {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return err
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, err := r.accessibleSpaceLocked(actor, config.SpaceID); err != nil {
		return err
	}
	config.UserID = actor
	config.SecondaryFeatures = append([]string(nil), config.SecondaryFeatures...)
	r.workspaceConfigs[userSpaceKey{userID: actor, spaceID: config.SpaceID}] = config
	return nil
}

func (r *Repository) GetFeatureData(
	_ context.Context,
	actorUserID, spaceID, featureCode string,
) (space.FeatureData, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return space.FeatureData{}, err
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	if _, err := r.accessibleSpaceLocked(actor, spaceID); err != nil {
		return space.FeatureData{}, err
	}
	item, ok := r.features[featureKey{
		userID:      actor,
		spaceID:     spaceID,
		featureCode: featureCode,
	}]
	if !ok {
		return space.FeatureData{}, space.ErrFeatureDataNotFound
	}
	return cloneFeatureData(item), nil
}

func (r *Repository) PutFeatureData(
	_ context.Context,
	actorUserID string,
	item space.FeatureData,
	maxEntries int,
) (space.FeatureData, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return space.FeatureData{}, err
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, err := r.accessibleSpaceLocked(actor, item.SpaceID); err != nil {
		return space.FeatureData{}, err
	}

	key := featureKey{
		userID:      actor,
		spaceID:     item.SpaceID,
		featureCode: item.FeatureCode,
	}
	if _, exists := r.features[key]; !exists {
		count := 0
		for existing := range r.features {
			if existing.userID == actor && existing.spaceID == item.SpaceID {
				count++
			}
		}
		if count >= maxEntries {
			return space.FeatureData{}, fmt.Errorf(
				"%w: space has %d entries, max %d",
				space.ErrFeatureLimitExceeded,
				count,
				maxEntries,
			)
		}
	}
	item.UserID = actor
	item.Payload = append([]byte(nil), item.Payload...)
	r.features[key] = item
	return cloneFeatureData(item), nil
}

func (r *Repository) DeleteFeatureData(
	_ context.Context,
	actorUserID, spaceID, featureCode string,
) error {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return err
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, err := r.accessibleSpaceLocked(actor, spaceID); err != nil {
		return err
	}
	delete(r.features, featureKey{
		userID:      actor,
		spaceID:     spaceID,
		featureCode: featureCode,
	})
	return nil
}

func (r *Repository) ListCuratedContent(
	_ context.Context,
	actorUserID string,
	spaceID string,
) ([]space.CuratedContent, error) {
	actor, err := requireActor(actorUserID)
	if err != nil {
		return nil, err
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	if _, err := r.accessibleSpaceLocked(actor, spaceID); err != nil {
		return nil, err
	}
	return []space.CuratedContent{}, nil
}

func (r *Repository) accessibleSpaceLocked(actorUserID, spaceID string) (space.Space, error) {
	item, ok := r.spaces[spaceID]
	if !ok || item.UserID != actorUserID || item.IsDeleted {
		return space.Space{}, space.ErrSpaceNotFound
	}
	return item, nil
}

func requireActor(actorUserID string) (string, error) {
	if actorUserID == "" {
		return "", space.ErrInvalidActorID
	}
	return actorUserID, nil
}

func cloneSpace(item space.Space) space.Space {
	item.TargetDate = cloneDate(item.TargetDate)
	return item
}

func cloneDate(value *time.Time) *time.Time {
	if value == nil {
		return nil
	}
	cloned := *value
	return &cloned
}

func cloneWorkspaceConfig(config space.WorkspaceConfig) space.WorkspaceConfig {
	config.SecondaryFeatures = append([]string(nil), config.SecondaryFeatures...)
	return config
}

func cloneFeatureData(item space.FeatureData) space.FeatureData {
	item.Payload = append([]byte(nil), item.Payload...)
	return item
}
