package security

import (
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"
)

type internalClaimsContextKey struct{}

// InternalClaims identifies one delegated service-to-service request.
type InternalClaims struct {
	Issuer         string `json:"iss"`
	Audience       string `json:"aud"`
	Subject        string `json:"sub"`
	Scope          string `json:"scope"`
	UserID         string `json:"uid"`
	SpaceID        string `json:"sid"`
	ConversationID string `json:"cid"`
	RunID          string `json:"rid"`
	LeaseID        string   `json:"lid"`
	Generation     int64    `json:"gen"`
	AllowedTools   []string `json:"allowed_tools,omitempty"`
	IssuedAt       int64    `json:"iat"`
	ExpiresAt      int64  `json:"exp"`
	RequestID      string `json:"jti"`
}

type internalTokenHeader struct {
	Algorithm string `json:"alg"`
	Type      string `json:"typ"`
}

// SignInternalToken creates a compact HS256 token for private gRPC calls.
func SignInternalToken(secret []byte, claims InternalClaims, ttl time.Duration) (string, error) {
	if len(secret) < MinimumJWTSecretBytes {
		return "", fmt.Errorf(
			"internal auth secret must contain at least %d bytes",
			MinimumJWTSecretBytes,
		)
	}
	if ttl <= 0 {
		return "", errors.New("internal token TTL must be positive")
	}
	now := time.Now().UTC()
	if claims.IssuedAt == 0 {
		claims.IssuedAt = now.Unix()
	}
	if claims.ExpiresAt == 0 {
		claims.ExpiresAt = now.Add(ttl).Unix()
	}
	header, err := json.Marshal(internalTokenHeader{Algorithm: "HS256", Type: "JWT"})
	if err != nil {
		return "", err
	}
	payload, err := json.Marshal(claims)
	if err != nil {
		return "", err
	}
	unsigned := encodeTokenPart(header) + "." + encodeTokenPart(payload)
	signature := hmac.New(sha256.New, secret)
	_, _ = signature.Write([]byte(unsigned))
	return unsigned + "." + encodeTokenPart(signature.Sum(nil)), nil
}

// VerifyInternalToken validates signature, issuer, audience and expiration.
func VerifyInternalToken(
	secret []byte,
	raw string,
	expectedIssuer string,
	expectedAudience string,
	clockSkew time.Duration,
) (InternalClaims, error) {
	if clockSkew < 0 {
		return InternalClaims{}, errors.New("internal token clock skew must not be negative")
	}
	parts := strings.Split(raw, ".")
	if len(parts) != 3 {
		return InternalClaims{}, errors.New("internal token has an invalid format")
	}
	unsigned := parts[0] + "." + parts[1]
	signature, err := base64.RawURLEncoding.DecodeString(parts[2])
	if err != nil {
		return InternalClaims{}, errors.New("internal token signature is malformed")
	}
	expected := hmac.New(sha256.New, secret)
	_, _ = expected.Write([]byte(unsigned))
	if !hmac.Equal(signature, expected.Sum(nil)) {
		return InternalClaims{}, errors.New("internal token signature is invalid")
	}
	payload, err := base64.RawURLEncoding.DecodeString(parts[1])
	if err != nil {
		return InternalClaims{}, errors.New("internal token payload is malformed")
	}
	var claims InternalClaims
	if err := json.Unmarshal(payload, &claims); err != nil {
		return InternalClaims{}, errors.New("internal token claims are malformed")
	}
	now := time.Now().UTC().Unix()
	skewSeconds := int64(clockSkew / time.Second)
	if claims.ExpiresAt+skewSeconds <= now {
		return InternalClaims{}, errors.New("internal token has expired")
	}
	if claims.IssuedAt > now+skewSeconds {
		return InternalClaims{}, errors.New("internal token was issued in the future")
	}
	if claims.Issuer != expectedIssuer || claims.Audience != expectedAudience {
		return InternalClaims{}, errors.New("internal token issuer or audience is invalid")
	}
	return claims, nil
}

// WithInternalClaims stores verified delegated claims for a gRPC handler.
func WithInternalClaims(ctx context.Context, claims InternalClaims) context.Context {
	return context.WithValue(ctx, internalClaimsContextKey{}, claims)
}

// InternalClaimsFromContext returns claims injected by the internal auth interceptor.
func InternalClaimsFromContext(ctx context.Context) (InternalClaims, bool) {
	claims, ok := ctx.Value(internalClaimsContextKey{}).(InternalClaims)
	return claims, ok
}

func encodeTokenPart(value []byte) string {
	return base64.RawURLEncoding.EncodeToString(value)
}
