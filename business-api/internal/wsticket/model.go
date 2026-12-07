// Package wsticket issues and consumes short-lived, one-time WebSocket tickets.
package wsticket

import (
	"context"
	"time"
)

const (
	// DefaultTTL is the approved WebSocket ticket lifetime.
	DefaultTTL = 60 * time.Second

	// MaxResourceIDRunes matches ws_tickets.resource_id VARCHAR(64).
	MaxResourceIDRunes = 64
)

// Purpose identifies the WebSocket capability authorized by a ticket.
type Purpose string

const (
	PurposeRecite    Purpose = "RECITE"
	PurposeReading   Purpose = "READING"
	PurposeAssistant Purpose = "ASSISTANT"
)

// Valid reports whether the purpose is part of the frozen ticket contract.
func (p Purpose) Valid() bool {
	switch p {
	case PurposeRecite, PurposeReading, PurposeAssistant:
		return true
	default:
		return false
	}
}

// IssueInput is the service-level request for a ticket. The active space is
// resolved from UserPublicID by the repository; callers cannot choose it.
type IssueInput struct {
	UserPublicID string
	Purpose      Purpose
	ResourceID   string
}

// TicketDTO is the public issue response. Ticket is plaintext bearer material
// and is returned exactly once.
type TicketDTO struct {
	Ticket    string    `json:"ticket"`
	ExpiresAt time.Time `json:"expiresAt"`
}

// NewTicket is the persistence input. It deliberately has no plaintext ticket
// field: only TokenHash may cross the Repository boundary.
type NewTicket struct {
	UserPublicID string
	Purpose      Purpose
	ResourceID   string
	TokenHash    string
	CreatedAt    time.Time
	ExpiresAt    time.Time
}

// TicketRecord is the stored ticket identity without plaintext material.
type TicketRecord struct {
	InternalID      int64
	UserPublicID    string
	SpacePublicID   string
	Purpose         Purpose
	ResourceID      string
	TokenHash       string
	CreatedAt       time.Time
	ExpiresAt       time.Time
	UsedAt          *time.Time
	UserInternalID  int64
	SpaceInternalID int64
}

// ConsumeInput requests single use of a raw ticket for a purpose and resource.
type ConsumeInput struct {
	Ticket     string
	Purpose    Purpose
	ResourceID string
}

// ConsumeRequest is the repository-safe form of ConsumeInput.
type ConsumeRequest struct {
	TokenHash  string
	Purpose    Purpose
	ResourceID string
	Now        time.Time
}

// ConsumedTicket is the trusted binding recovered from a successfully consumed
// ticket. The plaintext ticket is never returned by the repository.
type ConsumedTicket struct {
	UserPublicID  string
	SpacePublicID string
	Purpose       Purpose
	ResourceID    string
	ExpiresAt     time.Time
}

// Repository persists only ticket hashes and must make consumption atomic.
type Repository interface {
	// CreateForActiveSpace resolves the user's active learning space and inserts
	// the ticket in one transaction.
	CreateForActiveSpace(ctx context.Context, ticket NewTicket) (TicketRecord, error)

	// Consume atomically marks a matching unused, unexpired ticket as used and
	// returns its trusted binding. Missing, expired, used, or mismatched tickets
	// must return ErrInvalidTicket without exposing which condition failed.
	Consume(ctx context.Context, request ConsumeRequest) (ConsumedTicket, error)
}

// Clock makes expiry deterministic in tests.
type Clock interface {
	Now() time.Time
}

// GeneratedTicket contains the one-time plaintext ticket and its SHA-256 hash.
type GeneratedTicket struct {
	Raw  string
	Hash string
}

// TokenGenerator creates opaque ticket material and hashes presented tickets.
type TokenGenerator interface {
	New() (GeneratedTicket, error)
	Hash(raw string) string
}
