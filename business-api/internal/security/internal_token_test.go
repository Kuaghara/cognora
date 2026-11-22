package security

import (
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
	claims, err := VerifyInternalToken(secret, token, "business-api", "ai-service")
	if err != nil {
		t.Fatal(err)
	}
	if claims.Subject != "usr_1" || claims.SpaceID != "space_1" {
		t.Fatalf("unexpected claims: %+v", claims)
	}
	if _, err := VerifyInternalToken(secret, token, "ai-service", "business-api"); err == nil {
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
	); err == nil {
		t.Fatal("expected tampering to be rejected")
	}
}
