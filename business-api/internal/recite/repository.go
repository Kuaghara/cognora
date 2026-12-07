package recite

import (
	"context"
	"time"
)

// Repository persists recite articles and confirmed records. Every method is
// scoped by authenticated actor public ID and active space public ID. Cross
// user, cross space, missing, and soft-deleted resources are indistinguishable
// from not found.
type Repository interface {
	ResolveActiveSpaceID(ctx context.Context, actorUserID string) (string, error)
	ListArticles(
		ctx context.Context,
		actorUserID, spaceID string,
		offset, limit int,
	) ([]Article, error)
	GetArticle(
		ctx context.Context,
		actorUserID, spaceID, articlePublicID string,
	) (Article, error)
	CreateArticle(
		ctx context.Context,
		actorUserID, spaceID string,
		article Article,
	) (Article, error)
	UpdateArticle(
		ctx context.Context,
		actorUserID, spaceID string,
		article Article,
	) (Article, error)
	SoftDeleteArticle(
		ctx context.Context,
		actorUserID, spaceID, articlePublicID string,
		deletedAt time.Time,
	) error
	CreateCheckSession(
		ctx context.Context,
		actorUserID, spaceID, articlePublicID, sessionPublicID string,
		startedAt, expiresAt time.Time,
	) (CheckSession, error)
	GetCheckSession(
		ctx context.Context,
		actorUserID, spaceID, sessionPublicID string,
		now time.Time,
	) (StoredCheckSession, error)
	SaveCheckTranscript(
		ctx context.Context,
		actorUserID, spaceID, sessionPublicID string,
		result ASRResult,
		submittedAt time.Time,
	) error
	BeginCheckFinish(
		ctx context.Context,
		actorUserID, spaceID, sessionPublicID string,
		now time.Time,
	) (StoredCheckSession, error)
	ReleaseCheckFinish(
		ctx context.Context,
		actorUserID, spaceID, sessionPublicID string,
	) error
	CompleteCheck(
		ctx context.Context,
		actorUserID, spaceID string,
		result CheckResult,
	) (CheckResult, error)
	ConfirmCheck(
		ctx context.Context,
		actorUserID, spaceID string,
		sessionPublicID, idempotencyKeyHash, requestHash string,
		candidate Record,
		now time.Time,
	) (Record, bool, error)
	CancelCheck(
		ctx context.Context,
		actorUserID, spaceID, sessionPublicID string,
		cancelledAt time.Time,
	) error
	CreateRecordIdempotent(
		ctx context.Context,
		actorUserID, spaceID string,
		record Record,
	) (Record, bool, error)
}
