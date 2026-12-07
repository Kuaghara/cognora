package space

import (
	"context"
	"time"
)

// Repository persists spaces and their space-scoped configuration.
//
// Every method accepts actorUserID explicitly. Implementations must scope reads
// and writes by both actorUserID and spaceID and must return ErrSpaceNotFound
// for missing, deleted, or cross-user spaces.
type Repository interface {
	ListSpaces(ctx context.Context, actorUserID string) ([]Space, error)
	GetSpace(ctx context.Context, actorUserID, spaceID string) (Space, error)
	GetCurrentSpace(ctx context.Context, actorUserID string) (Space, error)

	// CreateAndActivateSpace and ActivateSpace must deactivate every other
	// non-deleted space for the same user and activate the selected space in one
	// database transaction.
	CreateAndActivateSpace(ctx context.Context, actorUserID string, space Space) (Space, error)
	UpdateSpace(ctx context.Context, actorUserID string, space Space) (Space, error)
	SoftDeleteSpace(ctx context.Context, actorUserID, spaceID string, deletedAt time.Time) error
	ActivateSpace(ctx context.Context, actorUserID, spaceID string, activatedAt time.Time) (Space, error)

	GetAssistantPersona(ctx context.Context, actorUserID, spaceID string) (AssistantPersona, error)
	UpsertAssistantPersona(ctx context.Context, actorUserID string, persona AssistantPersona) error

	GetWorkspaceConfig(ctx context.Context, actorUserID, spaceID string) (WorkspaceConfig, error)
	UpsertWorkspaceConfig(ctx context.Context, actorUserID string, config WorkspaceConfig) error

	GetFeatureData(ctx context.Context, actorUserID, spaceID, featureCode string) (FeatureData, error)
	// PutFeatureData must atomically enforce maxEntries for new feature codes.
	// Updating an existing (userID, spaceID, featureCode) record must not increase
	// the count and must not violate the uniqueness constraint.
	PutFeatureData(
		ctx context.Context,
		actorUserID string,
		item FeatureData,
		maxEntries int,
	) (FeatureData, error)
	DeleteFeatureData(ctx context.Context, actorUserID, spaceID, featureCode string) error
	ListCuratedContent(
		ctx context.Context,
		actorUserID string,
		spaceID string,
	) ([]CuratedContent, error)
}
