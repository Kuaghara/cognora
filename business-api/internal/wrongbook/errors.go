package wrongbook

import "errors"

var (
	ErrInvalidActor      = errors.New("actor user id is required")
	ErrInvalidInput      = errors.New("wrong-book input is invalid")
	ErrNotFound          = errors.New("wrong-book entry not found")
	ErrConflict          = errors.New("wrong-book conflict")
	ErrNoActiveSpace     = errors.New("no active space")
	ErrPublicIDRange     = errors.New("wrong-book public ID segment exceeds four digits")
	ErrPublicIDCollision = errors.New("wrong-book public ID collision")
)
