package wsticket

import "errors"

var (
	// ErrInvalidInput is a malformed issue or consume request.
	ErrInvalidInput = errors.New("invalid websocket ticket input")

	// ErrInvalidTicket intentionally covers missing, expired, used, deleted,
	// ownership-mismatched, purpose-mismatched, and resource-mismatched tickets.
	ErrInvalidTicket = errors.New("invalid websocket ticket")

	// ErrNoActiveSpace means an authenticated user has no active learning space.
	ErrNoActiveSpace = errors.New("no active learning space")
)
