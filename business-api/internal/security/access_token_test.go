package security

import (
	"bytes"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/golang-jwt/jwt/v5"
)

type fixedClock struct {
	now time.Time
}

func (c fixedClock) Now() time.Time {
	return c.now
}

func validAccessTokenConfig() AccessTokenConfig {
	return AccessTokenConfig{
		Secret:   bytes.Repeat([]byte{0x42}, MinimumJWTSecretBytes),
		Issuer:   "business-api",
		Audience: "zhijian-client",
		TTL:      DefaultAccessTokenTTL,
	}
}

func TestAccessTokenIssueAndVerify(t *testing.T) {
	t.Parallel()

	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service, err := NewAccessTokenService(validAccessTokenConfig(), fixedClock{now: now})
	if err != nil {
		t.Fatalf("create service: %v", err)
	}

	issued, err := service.IssueAccessToken("user-public-id", "alice")
	if err != nil {
		t.Fatalf("issue access token: %v", err)
	}
	if issued.Token == "" {
		t.Fatal("issued token must not be empty")
	}
	if !issued.ExpiresAt.Equal(now.Add(DefaultAccessTokenTTL)) {
		t.Fatalf("unexpected expiration: %s", issued.ExpiresAt)
	}

	claims, err := service.VerifyAccessToken(issued.Token)
	if err != nil {
		t.Fatalf("verify access token: %v", err)
	}
	if claims.UserPublicID != "user-public-id" {
		t.Fatalf("unexpected user public id: %q", claims.UserPublicID)
	}
	if claims.Username != "alice" {
		t.Fatalf("unexpected username: %q", claims.Username)
	}
	if claims.Subject != "user-public-id" {
		t.Fatalf("unexpected subject: %q", claims.Subject)
	}
	if claims.Issuer != "business-api" {
		t.Fatalf("unexpected issuer: %q", claims.Issuer)
	}
	if len(claims.Audience) != 1 || claims.Audience[0] != "zhijian-client" {
		t.Fatalf("unexpected audience: %#v", claims.Audience)
	}
	if claims.ID == "" {
		t.Fatal("jti must be present")
	}
	if claims.IssuedAt == nil || !claims.IssuedAt.Time.Equal(now) {
		t.Fatalf("unexpected issued-at: %#v", claims.IssuedAt)
	}
	if claims.ExpiresAt == nil || !claims.ExpiresAt.Time.Equal(now.Add(DefaultAccessTokenTTL)) {
		t.Fatalf("unexpected expiration claim: %#v", claims.ExpiresAt)
	}
}

func TestAccessTokenExpires(t *testing.T) {
	t.Parallel()

	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	clock := &mutableClock{now: now}
	service, err := NewAccessTokenService(validAccessTokenConfig(), clock)
	if err != nil {
		t.Fatalf("create service: %v", err)
	}
	issued, err := service.IssueAccessToken("user-public-id", "alice")
	if err != nil {
		t.Fatalf("issue access token: %v", err)
	}

	clock.now = now.Add(DefaultAccessTokenTTL - time.Second)
	if _, err := service.VerifyAccessToken(issued.Token); err != nil {
		t.Fatalf("token should still be valid: %v", err)
	}
	clock.now = now.Add(DefaultAccessTokenTTL)
	if _, err := service.VerifyAccessToken(issued.Token); !errors.Is(err, ErrInvalidAccessToken) {
		t.Fatalf("expected ErrInvalidAccessToken at expiration, got %v", err)
	}
}

func TestAccessTokenRejectsTampering(t *testing.T) {
	t.Parallel()

	service, err := NewAccessTokenService(validAccessTokenConfig(), fixedClock{now: time.Now().UTC()})
	if err != nil {
		t.Fatalf("create service: %v", err)
	}
	issued, err := service.IssueAccessToken("user-public-id", "alice")
	if err != nil {
		t.Fatalf("issue access token: %v", err)
	}

	segments := strings.Split(issued.Token, ".")
	if len(segments) != 3 || len(segments[1]) == 0 {
		t.Fatalf("unexpected JWT shape: %q", issued.Token)
	}
	payload := []byte(segments[1])
	if payload[0] == 'A' {
		payload[0] = 'B'
	} else {
		payload[0] = 'A'
	}
	segments[1] = string(payload)
	tampered := strings.Join(segments, ".")
	if _, err := service.VerifyAccessToken(tampered); !errors.Is(err, ErrInvalidAccessToken) {
		t.Fatalf("expected tampered token rejection, got %v", err)
	}
}

func TestAccessTokenRejectsWrongIssuerAndAudience(t *testing.T) {
	t.Parallel()

	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	verifier, err := NewAccessTokenService(validAccessTokenConfig(), fixedClock{now: now})
	if err != nil {
		t.Fatalf("create verifier: %v", err)
	}

	tests := []struct {
		name   string
		mutate func(*AccessTokenConfig)
	}{
		{
			name: "issuer",
			mutate: func(config *AccessTokenConfig) {
				config.Issuer = "another-issuer"
			},
		},
		{
			name: "audience",
			mutate: func(config *AccessTokenConfig) {
				config.Audience = "another-audience"
			},
		},
	}
	for _, test := range tests {
		test := test
		t.Run(test.name, func(t *testing.T) {
			config := validAccessTokenConfig()
			test.mutate(&config)
			issuer, err := NewAccessTokenService(config, fixedClock{now: now})
			if err != nil {
				t.Fatalf("create issuer: %v", err)
			}
			issued, err := issuer.IssueAccessToken("user-public-id", "alice")
			if err != nil {
				t.Fatalf("issue access token: %v", err)
			}
			if _, err := verifier.VerifyAccessToken(issued.Token); !errors.Is(err, ErrInvalidAccessToken) {
				t.Fatalf("expected invalid token error, got %v", err)
			}
		})
	}
}

func TestAccessTokenRejectsUnexpectedAlgorithm(t *testing.T) {
	t.Parallel()

	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	config := validAccessTokenConfig()
	service, err := NewAccessTokenService(config, fixedClock{now: now})
	if err != nil {
		t.Fatalf("create service: %v", err)
	}

	claims := AccessTokenClaims{
		UserPublicID: "user-public-id",
		Username:     "alice",
		RegisteredClaims: jwt.RegisteredClaims{
			Issuer:    config.Issuer,
			Subject:   "user-public-id",
			Audience:  jwt.ClaimStrings{config.Audience},
			ExpiresAt: jwt.NewNumericDate(now.Add(time.Minute)),
			IssuedAt:  jwt.NewNumericDate(now),
			ID:        "fixed-jti",
		},
	}
	token, err := jwt.NewWithClaims(jwt.SigningMethodHS384, claims).SignedString(config.Secret)
	if err != nil {
		t.Fatalf("sign HS384 token: %v", err)
	}
	if _, err := service.VerifyAccessToken(token); !errors.Is(err, ErrInvalidAccessToken) {
		t.Fatalf("expected algorithm rejection, got %v", err)
	}
}

func TestAccessTokenRejectsMissingRequiredClaims(t *testing.T) {
	t.Parallel()

	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	config := validAccessTokenConfig()
	service, err := NewAccessTokenService(config, fixedClock{now: now})
	if err != nil {
		t.Fatalf("create service: %v", err)
	}

	claims := jwt.MapClaims{
		"userPublicId": "user-public-id",
		"username":     "alice",
		"iss":          config.Issuer,
		"aud":          config.Audience,
		"iat":          now.Unix(),
		"exp":          now.Add(time.Minute).Unix(),
	}
	token, err := jwt.NewWithClaims(jwt.SigningMethodHS256, claims).SignedString(config.Secret)
	if err != nil {
		t.Fatalf("sign token: %v", err)
	}
	if _, err := service.VerifyAccessToken(token); !errors.Is(err, ErrInvalidAccessToken) {
		t.Fatalf("expected missing-jti rejection, got %v", err)
	}
}

func TestAccessTokenIDsAreRandom(t *testing.T) {
	t.Parallel()

	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service, err := NewAccessTokenService(validAccessTokenConfig(), fixedClock{now: now})
	if err != nil {
		t.Fatalf("create service: %v", err)
	}

	seen := make(map[string]struct{}, 32)
	for i := 0; i < 32; i++ {
		issued, err := service.IssueAccessToken("user-public-id", "alice")
		if err != nil {
			t.Fatalf("issue token %d: %v", i, err)
		}
		claims, err := service.VerifyAccessToken(issued.Token)
		if err != nil {
			t.Fatalf("verify token %d: %v", i, err)
		}
		if _, exists := seen[claims.ID]; exists {
			t.Fatalf("duplicate jti: %q", claims.ID)
		}
		seen[claims.ID] = struct{}{}
	}
}

func TestNewAccessTokenServiceRejectsInvalidConfig(t *testing.T) {
	t.Parallel()

	tests := []struct {
		name   string
		config AccessTokenConfig
	}{
		{name: "short secret", config: func() AccessTokenConfig {
			c := validAccessTokenConfig()
			c.Secret = []byte("short")
			return c
		}()},
		{name: "empty issuer", config: func() AccessTokenConfig {
			c := validAccessTokenConfig()
			c.Issuer = " "
			return c
		}()},
		{name: "empty audience", config: func() AccessTokenConfig {
			c := validAccessTokenConfig()
			c.Audience = ""
			return c
		}()},
		{name: "non-positive ttl", config: func() AccessTokenConfig {
			c := validAccessTokenConfig()
			c.TTL = 0
			return c
		}()},
	}
	for _, test := range tests {
		test := test
		t.Run(test.name, func(t *testing.T) {
			_, err := NewAccessTokenService(test.config, fixedClock{now: time.Now()})
			if err == nil {
				t.Fatal("expected invalid config error")
			}
			if strings.Contains(err.Error(), string(test.config.Secret)) {
				t.Fatal("configuration error must not expose the JWT secret")
			}
		})
	}
}

type mutableClock struct {
	now time.Time
}

func (c *mutableClock) Now() time.Time {
	return c.now
}
