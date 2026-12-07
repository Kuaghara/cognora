package security

import (
	"encoding/base64"
	"encoding/json"
	"strings"
	"testing"
	"time"
)

func TestInternalTokenRoundTripAndRejectsAudienceMismatch(t *testing.T) {
	secret := []byte("0123456789abcdef0123456789abcdef")
	token, err := SignInternalToken(secret, InternalClaims{
		Issuer:    "business-api",
		Audience:  "ai-service",
		Subject:   "usr_1",
		Scope:     "assistant:chat",
		UserID:    "usr_1",
		SpaceID:   "space_1",
		RequestID: "request-1",
	}, time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	claims, err := VerifyInternalToken(secret, token, "business-api", "ai-service", 30*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	if claims.Subject != "usr_1" || claims.SpaceID != "space_1" {
		t.Fatalf("unexpected claims: %+v", claims)
	}
	if _, err := VerifyInternalToken(secret, token, "ai-service", "business-api", 30*time.Second); err == nil {
		t.Fatal("expected audience mismatch")
	}
}

func TestInternalTokenRejectsTampering(t *testing.T) {
	secret := []byte("0123456789abcdef0123456789abcdef")
	token, err := SignInternalToken(secret, InternalClaims{
		Issuer:    "ai-service",
		Audience:  "business-api",
		Subject:   "ai-service",
		Scope:     "business-tools:execute",
		RequestID: "request-1",
	}, time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := VerifyInternalToken(
		secret,
		token+"x",
		"ai-service",
		"business-api",
		30*time.Second,
	); err == nil {
		t.Fatal("expected tampering to be rejected")
	}
}

func TestInternalTokenIncludesEmptyLeaseIdentityClaims(t *testing.T) {
	secret := []byte("0123456789abcdef0123456789abcdef")
	token, err := SignInternalToken(secret, InternalClaims{
		Issuer:    "business-api",
		Audience:  "ai-service",
		Subject:   "usr_1",
		Scope:     "inference:photo-solve",
		UserID:    "usr_1",
		SpaceID:   "space_1",
		RequestID: "request-1",
	}, time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	parts := strings.Split(token, ".")
	if len(parts) != 3 {
		t.Fatalf("token parts = %d", len(parts))
	}
	payload, err := base64.RawURLEncoding.DecodeString(parts[1])
	if err != nil {
		t.Fatal(err)
	}
	var claims map[string]any
	if err := json.Unmarshal(payload, &claims); err != nil {
		t.Fatal(err)
	}
	for _, key := range []string{"uid", "sid", "cid", "rid", "lid", "gen"} {
		if _, ok := claims[key]; !ok {
			t.Errorf("lease identity claim %q is absent from token", key)
		}
	}
}
func TestInternalTokenUsesConfiguredClockSkew(t *testing.T) {
	secret := []byte("0123456789abcdef0123456789abcdef")
	now := time.Now().UTC()
	token, err := SignInternalToken(secret, InternalClaims{
		Issuer:    "ai-service",
		Audience:  "business-api",
		Subject:   "ai-service",
		Scope:     "business-tools:execute",
		IssuedAt:  now.Add(-time.Minute).Unix(),
		ExpiresAt: now.Add(-5 * time.Second).Unix(),
		RequestID: "request-1",
	}, time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := VerifyInternalToken(secret, token, "ai-service", "business-api", 0); err == nil {
		t.Fatal("expired token was accepted without clock skew")
	}
	if _, err := VerifyInternalToken(secret, token, "ai-service", "business-api", 30*time.Second); err != nil {
		t.Fatalf("token within configured clock skew was rejected: %v", err)
	}
}
