package photo

import "errors"

var (
	// ErrInvalidActorID means the authenticated user was not supplied.
	ErrInvalidActorID = errors.New("photo actor user id is required")
	// ErrInvalidSpaceID means the resolved active space is missing or malformed.
	ErrInvalidSpaceID = errors.New("photo space id is required")
	// ErrNoActiveSpace means the actor has no active, non-deleted space.
	ErrNoActiveSpace = errors.New("no active space")
	// ErrInvalidInput means a solve/judge payload is malformed.
	ErrInvalidInput = errors.New("invalid photo input")
	// ErrInvalidIdempotencyKey means the mutation lacked a usable key.
	ErrInvalidIdempotencyKey = errors.New("invalid idempotency key")
	// ErrInvalidRequestID means the AI request id is missing or too long.
	ErrInvalidRequestID = errors.New("invalid request id")
	// ErrInvalidImage means the uploaded image or client OCR text is invalid.
	ErrInvalidImage = errors.New("invalid photo image")
	// ErrInvalidAIResult means the injected PhotoSolve/PhotoJudge result failed
	// schema or business validation.
	ErrInvalidAIResult = errors.New("invalid photo ai result")
	// ErrInvalidJudgeSessionID means a judge session public id is malformed.
	ErrInvalidJudgeSessionID = errors.New("invalid judge session id")

	// ErrIdempotencyConflict means the same user/key was reused for a different
	// method, path, or request body.
	ErrIdempotencyConflict = errors.New("idempotency key conflict")
	// ErrIdempotencyInProgress means the first request with this key is active.
	ErrIdempotencyInProgress = errors.New("idempotency request in progress")
	// ErrIdempotencySnapshot means a stored replay snapshot is unreadable.
	ErrIdempotencySnapshot = errors.New("invalid idempotency response snapshot")

	// ErrJudgeSessionNotFound covers missing, cross-user, cross-space, and
	// inactive-space sessions to prevent resource probing.
	ErrJudgeSessionNotFound = errors.New("judge session not found")
	// ErrJudgeSessionExpired means the answer window elapsed.
	ErrJudgeSessionExpired = errors.New("judge session expired")
	// ErrJudgeSessionUnavailable means the session was completed or failed.
	ErrJudgeSessionUnavailable = errors.New("judge session unavailable")
	// ErrJudgeSessionBusy means another answer submission owns the session.
	ErrJudgeSessionBusy = errors.New("judge session busy")
	// ErrPhotoConflict means a generated public id already exists.
	ErrPhotoConflict = errors.New("photo record conflict")

	// ErrReferenceExpired means the TTL-bound AI/RULE reference needed to replay
	// a PhotoSolve is no longer available. The client can recover by solving again.
	ErrReferenceExpired = errors.New("photo reference expired")

	// ErrAIUnavailable is returned by the injected processor when ai-service is
	// unavailable. Concrete adapters may wrap it with more detail.
	ErrAIUnavailable = errors.New("photo ai service unavailable")

	// ErrHistoricalMigrationRequired blocks startup when legacy temporary answers
	// cannot be moved out of business_db.
	ErrHistoricalMigrationRequired = errors.New("photo historical migration required")
)
