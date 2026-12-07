package recommendation

import (
	"context"
	"time"
)

type Repository interface {
	ResolveActiveSpaceID(ctx context.Context, actorUserID string) (string, error)
	FindGroup(ctx context.Context, actorUserID, idempotencyKeyHash, requestHash string) (GenerateResult, bool, error)
	ClaimGroup(
		ctx context.Context,
		actorUserID, keyHash, requestHash string,
		expiresAt time.Time,
	) (GenerateResult, bool, error)
	CompleteGroup(
		ctx context.Context,
		actorUserID, spaceID, groupID, keyHash, requestHash string,
		items []Item,
		result GenerateResult,
	) (GenerateResult, error)
	ReleaseGroup(ctx context.Context, actorUserID, keyHash string) error
	SaveGroup(ctx context.Context, actorUserID, spaceID, groupID string, items []Item) (GenerateResult, error)
	List(ctx context.Context, actorUserID, spaceID string) ([]Item, error)
	Delete(ctx context.Context, actorUserID, spaceID, publicID string) error
}
