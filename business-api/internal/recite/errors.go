package recite

import "errors"

var (
	ErrInvalidActorID        = errors.New("recite actor user id is required")
	ErrInvalidSpaceID        = errors.New("recite space id is required")
	ErrInvalidArticleID      = errors.New("invalid recite article public id")
	ErrInvalidSessionID      = errors.New("invalid recite session id")
	ErrInvalidInput          = errors.New("invalid recite input")
	ErrInvalidSource         = errors.New("invalid recite article source")
	ErrInvalidASRResult      = errors.New("invalid ASR result")
	ErrInvalidAccuracy       = errors.New("invalid recite accuracy")
	ErrInvalidIdempotencyKey = errors.New("invalid idempotency key")

	ErrNoActiveSpace         = errors.New("no active space")
	ErrArticleNotFound       = errors.New("recite article not found")
	ErrArticleReadOnly       = errors.New("built-in recite article is read-only")
	ErrArticleConflict       = errors.New("recite article conflict")
	ErrSessionNotFound       = errors.New("recite check session not found")
	ErrSessionConflict       = errors.New("recite check session conflict")
	ErrSessionExpired        = errors.New("recite check session expired")
	ErrSessionNotFinished    = errors.New("recite check session has not finished")
	ErrSessionBusy           = errors.New("recite check session is busy")
	ErrCheckCancelled        = errors.New("recite check cancelled")
	ErrCheckAlreadyConfirmed = errors.New("recite check already confirmed")
	ErrIdempotencyConflict   = errors.New("recite idempotency conflict")
	ErrASRUnavailable        = errors.New("recite ASR unavailable")
	ErrRecordConflict        = errors.New("recite record conflict")
)
