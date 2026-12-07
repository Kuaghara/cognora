// Package user defines the authentication-facing user domain.
package user

import (
	"errors"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"golang.org/x/text/cases"
	"golang.org/x/text/unicode/norm"
)

const (
	// MaxUsernameRunes bounds the canonical username representation used for lookup.
	MaxUsernameRunes = 64
)

var (
	// ErrNotFound means the requested user does not exist.
	ErrNotFound = errors.New("user not found")
	// ErrUsernameConflict means the normalized username is already owned by another user.
	ErrUsernameConflict = errors.New("username conflict")
)

// User is the internal user aggregate. ID is a database identifier and must
// never be placed in an API DTO or token claim. PublicID is the stable external
// identity shown to clients.
type User struct {
	ID           int64
	PublicID     string
	Username     string
	PasswordHash string
	DisplayName  string
	AvatarKey    string
	Grade        string
	CreatedAt    time.Time
	UpdatedAt    time.Time
}

// ProfileDTO is the only user representation exposed outside the auth boundary.
type ProfileDTO struct {
	PublicID    string `json:"publicId"`
	Username    string `json:"username"`
	DisplayName string `json:"displayName"`
	AvatarKey   string `json:"avatarKey"`
	Grade       string `json:"grade"`
}

// ProfilePatch contains optional profile fields. A nil pointer means "leave
// unchanged"; an empty Grade pointer explicitly clears the grade.
type ProfilePatch struct {
	Username    *string
	DisplayName *string
	AvatarKey   *string
	Grade       *string
}

// ToProfileDTO removes internal identifiers and credentials from a User.
func (u User) ToProfileDTO() ProfileDTO {
	return ProfileDTO{
		PublicID:    u.PublicID,
		Username:    u.Username,
		DisplayName: u.DisplayName,
		AvatarKey:   u.AvatarKey,
		Grade:       u.Grade,
	}
}

// NormalizeUsername returns the canonical value used for uniqueness and login.
// It trims surrounding space, applies Unicode NFKC normalization, then applies
// Unicode case folding so visually equivalent forms cannot create duplicate users.
func NormalizeUsername(raw string) string {
	normalized := norm.NFKC.String(strings.TrimSpace(raw))
	return cases.Fold().String(normalized)
}

// ValidateNormalizedUsername checks the canonical username shape. Callers must
// normalize before calling this function.
func ValidateNormalizedUsername(username string) error {
	if username == "" || utf8.RuneCountInString(username) > MaxUsernameRunes {
		return errors.New("invalid username length")
	}
	for _, r := range username {
		if unicode.IsControl(r) {
			return errors.New("username contains control characters")
		}
	}
	return nil
}
