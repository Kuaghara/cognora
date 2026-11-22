// Package idempotency reserves and replays mutation responses.
package idempotency

import (
	"context"
	"errors"
	"time"
)

var (
	ErrConflict   = errors.New("idempotency key was used for a different request")
	ErrInProgress = errors.New("idempotent operation is still running")
	ErrNotFound   = errors.New("idempotency reservation was not found")
)

// Snapshot is the replayable HTTP response captured for an idempotent request.
type Snapshot struct {
	Status  int               `json:"status"`
	Headers map[string]string `json:"headers"`
	Body    []byte            `json:"body"`
}

// ClaimResult describes whether the caller acquired the operation or should
// replay a completed response.
type ClaimResult struct {
	Acquired bool
	Snapshot *Snapshot
}

// Service is the idempotency boundary consumed by HTTP middleware.
type Service interface {
	Claim(
		ctx context.Context,
		actorUserID string,
		key string,
		method string,
		path string,
		requestHash string,
		ttl time.Duration,
	) (ClaimResult, error)
	Complete(
		ctx context.Context,
		actorUserID string,
		key string,
		requestHash string,
		snapshot Snapshot,
	) error
	Release(
		ctx context.Context,
		actorUserID string,
		key string,
		requestHash string,
	) error
}
