package report

import "errors"

var (
	ErrInvalidActor           = errors.New("actor user id is required")
	ErrNoActiveSpace          = errors.New("no active space")
	ErrInterpreterUnavailable = errors.New("report interpreter unavailable")
)
