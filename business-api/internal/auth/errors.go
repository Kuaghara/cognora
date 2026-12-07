package auth

import "errors"

var (
	// ErrInvalidInput is a stable service-level validation error.
	ErrInvalidInput = errors.New("invalid auth input")
	// ErrInvalidCredentials intentionally covers both unknown users and wrong passwords.
	ErrInvalidCredentials = errors.New("invalid credentials")
	// ErrUsernameConflict maps to the public username-conflict response.
	ErrUsernameConflict = errors.New("username conflict")
	// ErrInvalidRefreshToken covers unknown, expired, revoked, or device-mismatched tokens.
	ErrInvalidRefreshToken = errors.New("invalid refresh token")
	// ErrRefreshReplay means a token that already rotated was presented again.
	ErrRefreshReplay = errors.New("refresh token replay")
	// ErrCurrentPasswordIncorrect is returned when changing a password without the current password.
	ErrCurrentPasswordIncorrect = errors.New("current password is incorrect")
	// ErrUserNotFound is used when an authenticated principal no longer resolves to a user.
	ErrUserNotFound = errors.New("user not found")
)
