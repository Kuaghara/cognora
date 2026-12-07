// Package lease owns business-side authority for delegated AI Run leases.
package lease

import (
	"context"
	"errors"
	"time"
)

var (
	ErrInvalid  = errors.New("run lease is invalid")
	ErrInactive = errors.New("run lease is inactive or expired")
	ErrMismatch = errors.New("run lease generation or identity does not match")
)

// Record is the business-authorized identity of one Run lease generation.
type Record struct {
	RunID          string
	LeaseID        string
	Generation     uint64
	UserPublicID   string
	SpacePublicID  string
	ConversationID string
	ExpiresAt      time.Time
}

// Service registers, validates and revokes delegated Run leases.
type Service interface {
	Register(ctx context.Context, record Record) error
	Validate(ctx context.Context, record Record) error
	Revoke(ctx context.Context, runID string, generation uint64) error
}
