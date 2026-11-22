package auth

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"errors"
)

const randomIDBytes = 16

// SecureRefreshTokenGenerator creates 256-bit opaque refresh tokens and stores
// only their SHA-256 hashes. The raw token is returned exactly once.
type SecureRefreshTokenGenerator struct{}

func (SecureRefreshTokenGenerator) NewFamilyID() (string, error) {
	return randomPrefixedID("fam_")
}

func (SecureRefreshTokenGenerator) NewToken() (GeneratedRefreshToken, error) {
	raw, err := randomURLToken(32)
	if err != nil {
		return GeneratedRefreshToken{}, err
	}
	id, err := randomPrefixedID("rt_")
	if err != nil {
		return GeneratedRefreshToken{}, err
	}
	return GeneratedRefreshToken{ID: id, Raw: raw, Hash: SecureRefreshTokenGenerator{}.Hash(raw)}, nil
}

func (SecureRefreshTokenGenerator) Hash(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])
}

// SecurePublicIDGenerator creates opaque user public IDs.
type SecurePublicIDGenerator struct{}

func (SecurePublicIDGenerator) NewPublicID() (string, error) {
	return randomPrefixedID("usr_")
}

func randomPrefixedID(prefix string) (string, error) {
	value, err := randomURLToken(randomIDBytes)
	if err != nil {
		return "", err
	}
	return prefix + value, nil
}

func randomURLToken(size int) (string, error) {
	if size <= 0 {
		return "", errors.New("random token size must be positive")
	}
	buf := make([]byte, size)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(buf), nil
}
