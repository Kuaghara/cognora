package security

import (
	"errors"
	"fmt"

	"golang.org/x/crypto/bcrypt"
)

const (
	// DefaultBcryptCost is the default cost for new password hashes.
	DefaultBcryptCost = 12
)

var (
	// ErrInvalidBcryptCost indicates a bcrypt cost outside the supported range.
	ErrInvalidBcryptCost = errors.New("invalid bcrypt cost")
)

// PasswordHasher hashes and verifies passwords without exposing their
// plaintext representation.
type PasswordHasher interface {
	HashPassword(password string) (string, error)
	VerifyPassword(password, encodedHash string) bool
}

// BcryptPasswordHasher implements PasswordHasher with bcrypt.
type BcryptPasswordHasher struct {
	cost int
}

// NewBcryptPasswordHasher creates a bcrypt password hasher with the requested
// cost. Use bcrypt.MinCost in tests and DefaultBcryptCost outside tests.
func NewBcryptPasswordHasher(cost int) (*BcryptPasswordHasher, error) {
	if cost < bcrypt.MinCost || cost > bcrypt.MaxCost {
		return nil, fmt.Errorf("%w: %d", ErrInvalidBcryptCost, cost)
	}
	return &BcryptPasswordHasher{cost: cost}, nil
}

// HashPassword returns a salted bcrypt hash.
func (h *BcryptPasswordHasher) HashPassword(password string) (string, error) {
	hash, err := bcrypt.GenerateFromPassword([]byte(password), h.cost)
	if err != nil {
		return "", fmt.Errorf("hash password: %w", err)
	}
	return string(hash), nil
}

// VerifyPassword compares a plaintext password with a bcrypt hash. Malformed
// hashes and mismatched passwords both return false.
func (h *BcryptPasswordHasher) VerifyPassword(password, encodedHash string) bool {
	return bcrypt.CompareHashAndPassword([]byte(encodedHash), []byte(password)) == nil
}
