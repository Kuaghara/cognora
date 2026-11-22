package recommendation

import "errors"

var (
	ErrInvalidActor          = errors.New("actor user id is required")
	ErrInvalidInput          = errors.New("recommendation input is invalid")
	ErrNotFound              = errors.New("recommendation not found")
	ErrNoActiveSpace         = errors.New("no active space")
	ErrIdempotencyConflict   = errors.New("recommendation idempotency conflict")
	ErrIdempotencyInProgress = errors.New("recommendation idempotency request in progress")
	ErrGeneratorUnavailable  = errors.New("recommendation generator unavailable")
)
