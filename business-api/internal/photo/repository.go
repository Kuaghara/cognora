package photo

import (
	"context"
	"time"
)

// HistoricalMigrationRepository performs the retry-safe, staged migration of
// legacy PhotoSolve snapshots. It never silently skips an unreadable row.
type HistoricalMigrationRepository interface {
	PreflightHistoricalPhotoSolve(ctx context.Context) (HistoricalPhotoMigrationReport, error)
	ReadHistoricalPhotoReferences(ctx context.Context) ([]HistoricalPhotoReference, error)
	MarkHistoricalPhotoReferencesRestored(ctx context.Context, references []HistoricalPhotoReference) error
	RedactHistoricalPhotoSolve(
		ctx context.Context,
		references []HistoricalPhotoReference,
	) (HistoricalPhotoMigrationReport, error)
	AssertHistoricalPhotoSolveClean(ctx context.Context) (HistoricalPhotoMigrationReport, error)
	ClearHistoricalProblemAnswers(ctx context.Context) (int, error)
	PurgeHistoricalPhotoReferences(ctx context.Context) (int, error)
}

// Repository persists photo business facts and idempotency reservations.
//
// Every method scopes by the authenticated user public id. Mutating methods also
// verify that the supplied space is still the actor's active, non-deleted
// space. Missing/cross-user/cross-space sessions must be indistinguishable.
type Repository interface {
	// ResolveActiveSpaceID returns the actor's active, non-deleted space.
	ResolveActiveSpaceID(ctx context.Context, actorUserID string) (string, error)

	// ClaimIdempotency atomically inserts a reservation or returns the completed
	// response associated with the same user and key. A non-nil snapshot is a
	// replay. Same key with different method/path/hash returns
	// ErrIdempotencyConflict; an unfinished reservation returns
	// ErrIdempotencyInProgress.
	ClaimIdempotency(
		ctx context.Context,
		actorUserID string,
		item IdempotencyRecord,
	) (IdempotencyClaim, error)

	// ReleaseIdempotency removes only the caller's unfinished reservation for
	// the same request hash. It is used on cancellation or pre-commit failure so
	// no half-finished idempotency record remains.
	ReleaseIdempotency(
		ctx context.Context,
		actorUserID, key, requestHash string,
	) error

	// CompleteSolve inserts the SOLVE record and SOLVED optional-judge session,
	// links them, and stores the solve response snapshot atomically.
	CompleteSolve(
		ctx context.Context,
		actorUserID, spaceID string,
		problem ProblemRecord,
		session JudgeSession,
		idempotency IdempotencyRecord,
	) error

	// BeginJudge atomically checks the reservation, TTL, and SOLVED state, then
	// changes the session to JUDGING. It returns the locked problem/session data
	// needed for PhotoJudge.
	BeginJudge(
		ctx context.Context,
		actorUserID, spaceID, judgeSessionID string,
		idempotency IdempotencyRecord,
		now time.Time,
	) (JudgeContext, error)

	// CompleteJudge updates the existing problem record to JUDGE, marks the
	// session COMPLETED, and stores the judge response snapshot atomically.
	CompleteJudge(
		ctx context.Context,
		actorUserID, spaceID string,
		problem ProblemRecord,
		session JudgeSession,
		idempotency IdempotencyRecord,
	) error

	// FailJudge changes a JUDGING session to FAILED but never changes the
	// completed SOLVE problem record.
	FailJudge(ctx context.Context, actorUserID, spaceID, judgeSessionID string, now time.Time) error

	// ExpireJudgeSessions transitions unfinished sessions past expires_at to
	// EXPIRED. The limit must be positive.
	ExpireJudgeSessions(ctx context.Context, now time.Time, limit int) (int, error)
}
