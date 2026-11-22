package approval

import "errors"

var (
	ErrInvalidInput    = errors.New("approval grant input is invalid")
	ErrUnsupportedTool = errors.New("tool does not support approval grants")
	ErrNotFound        = errors.New("approval grant was not found")
	ErrConflict        = errors.New("approval grant already exists")
	ErrExpired         = errors.New("approval grant has expired")
	ErrConsumed        = errors.New("approval grant has already been consumed")
	ErrMismatch        = errors.New("approval grant does not match the execution request")
)
