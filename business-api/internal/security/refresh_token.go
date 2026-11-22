package security

import (
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"errors"
	"fmt"
	"time"
)

const (
	// DefaultRefreshTokenTTL is the approved refresh token lifetime.
	DefaultRefreshTokenTTL = 30 * 24 * time.Hour
	// DefaultRefreshTokenEntropyBytes is the number of random bytes in a
	// refresh token.
	DefaultRefreshTokenEntropyBytes = 32
	// MinimumRefreshTokenEntropyBytes prevents weak token configuration.
	MinimumRefreshTokenEntropyBytes = 32
)

// RefreshTokenConfig configures refresh token generation.
type RefreshTokenConfig struct {
	TTL          time.Duration
	EntropyBytes int
}

// RefreshToken is the one-time plaintext value plus a hash suitable for
// persistence. Never persist Value.
type RefreshToken struct {
	Value     string
	Hash      string
	ExpiresAt time.Time
}

// RefreshTokenService generates cryptographically random refresh tokens.
type RefreshTokenService struct {
	ttl          time.Duration
	entropyBytes int
	clock        Clock
}

// NewRefreshTokenService validates configuration and creates a generator.
func NewRefreshTokenService(config RefreshTokenConfig, clock Clock) (*RefreshTokenService, error) {
	if config.TTL <= 0 {
		return nil, errors.New("refresh token ttl must be positive")
	}
	if config.EntropyBytes < MinimumRefreshTokenEntropyBytes {
		return nil, fmt.Errorf("refresh token entropy must be at least %d bytes", MinimumRefreshTokenEntropyBytes)
	}
	return &RefreshTokenService{
		ttl:          config.TTL,
		entropyBytes: config.EntropyBytes,
		clock:        clockOrDefault(clock),
	}, nil
}

// Generate returns a new refresh token, its persisted SHA-256 hash, and expiry.
func (s *RefreshTokenService) Generate() (RefreshToken, error) {
	value, err := randomURLToken(s.entropyBytes)
	if err != nil {
		return RefreshToken{}, fmt.Errorf("generate refresh token: %w", err)
	}
	return RefreshToken{
		Value:     value,
		Hash:      HashRefreshTokenHex(value),
		ExpiresAt: s.clock.Now().Add(s.ttl),
	}, nil
}

// HashRefreshToken computes the raw SHA-256 digest of a refresh token.
func HashRefreshToken(value string) [sha256.Size]byte {
	return sha256.Sum256([]byte(value))
}

// HashRefreshTokenHex computes the lowercase hexadecimal SHA-256 digest used
// by persistence layers.
func HashRefreshTokenHex(value string) string {
	digest := HashRefreshToken(value)
	return hex.EncodeToString(digest[:])
}

// VerifyRefreshTokenHash compares a presented token with a stored hexadecimal
// digest in constant time. Malformed stored hashes return false.
func VerifyRefreshTokenHash(value, expectedHex string) bool {
	expected, err := hex.DecodeString(expectedHex)
	if err != nil || len(expected) != sha256.Size {
		return false
	}
	actual := HashRefreshToken(value)
	return subtle.ConstantTimeCompare(actual[:], expected) == 1
}
