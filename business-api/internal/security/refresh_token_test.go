package security

import (
	"encoding/base64"
	"fmt"
	"testing"
	"time"
)

func TestRefreshTokenServiceGenerate(t *testing.T) {
	t.Parallel()

	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service, err := NewRefreshTokenService(RefreshTokenConfig{
		TTL:          DefaultRefreshTokenTTL,
		EntropyBytes: DefaultRefreshTokenEntropyBytes,
	}, fixedClock{now: now})
	if err != nil {
		t.Fatalf("create service: %v", err)
	}

	token, err := service.Generate()
	if err != nil {
		t.Fatalf("generate refresh token: %v", err)
	}
	if token.Value == "" {
		t.Fatal("refresh token value must not be empty")
	}
	if token.Value == token.Hash {
		t.Fatal("refresh token must not store its plaintext as the hash")
	}
	if !token.ExpiresAt.Equal(now.Add(DefaultRefreshTokenTTL)) {
		t.Fatalf("unexpected expiration: %s", token.ExpiresAt)
	}
	if !VerifyRefreshTokenHash(token.Value, token.Hash) {
		t.Fatal("generated hash must match its token")
	}
	if VerifyRefreshTokenHash(token.Value+"x", token.Hash) {
		t.Fatal("different token must not match hash")
	}
	if VerifyRefreshTokenHash(token.Value, "not-hex") {
		t.Fatal("malformed hash must not match")
	}
	if VerifyRefreshTokenHash(token.Value, token.Hash[:len(token.Hash)-1]) {
		t.Fatal("wrong-length hash must not match")
	}
	if got := HashRefreshTokenHex(token.Value); got != token.Hash {
		t.Fatalf("hash helper mismatch: got %q want %q", got, token.Hash)
	}
}

func TestRefreshTokenRandomness(t *testing.T) {
	t.Parallel()

	service, err := NewRefreshTokenService(RefreshTokenConfig{
		TTL:          DefaultRefreshTokenTTL,
		EntropyBytes: DefaultRefreshTokenEntropyBytes,
	}, SystemClock{})
	if err != nil {
		t.Fatalf("create service: %v", err)
	}

	const count = 128
	values := make(map[string]struct{}, count)
	hashes := make(map[string]struct{}, count)
	for i := 0; i < count; i++ {
		token, err := service.Generate()
		if err != nil {
			t.Fatalf("generate token %d: %v", i, err)
		}
		decoded, err := base64.RawURLEncoding.DecodeString(token.Value)
		if err != nil {
			t.Fatalf("decode token %d: %v", i, err)
		}
		if len(decoded) != DefaultRefreshTokenEntropyBytes {
			t.Fatalf("token %d has %d entropy bytes, want %d", i, len(decoded), DefaultRefreshTokenEntropyBytes)
		}
		if _, exists := values[token.Value]; exists {
			t.Fatalf("duplicate refresh token at %d", i)
		}
		if _, exists := hashes[token.Hash]; exists {
			t.Fatalf("duplicate refresh token hash at %d", i)
		}
		values[token.Value] = struct{}{}
		hashes[token.Hash] = struct{}{}
	}
}

func TestRefreshTokenHashIsDeterministic(t *testing.T) {
	t.Parallel()

	const value = "fixed-refresh-token"
	first := HashRefreshToken(value)
	second := HashRefreshToken(value)
	if first != second {
		t.Fatal("SHA-256 hashes must be deterministic")
	}
	if got := HashRefreshTokenHex(value); got != fmt.Sprintf("%x", first) {
		t.Fatalf("hex hash mismatch: got %q", got)
	}
}

func TestNewRefreshTokenServiceRejectsInvalidConfig(t *testing.T) {
	t.Parallel()

	tests := []struct {
		name   string
		config RefreshTokenConfig
	}{
		{name: "zero ttl", config: RefreshTokenConfig{TTL: 0, EntropyBytes: 32}},
		{name: "negative ttl", config: RefreshTokenConfig{TTL: -time.Second, EntropyBytes: 32}},
		{name: "weak entropy", config: RefreshTokenConfig{TTL: time.Hour, EntropyBytes: 31}},
	}
	for _, test := range tests {
		test := test
		t.Run(test.name, func(t *testing.T) {
			if _, err := NewRefreshTokenService(test.config, SystemClock{}); err == nil {
				t.Fatal("expected invalid config error")
			}
		})
	}
}
