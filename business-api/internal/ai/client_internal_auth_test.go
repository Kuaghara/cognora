package ai

import (
	"context"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/security"
	"google.golang.org/grpc/metadata"
)

func TestWithInternalAuthCarriesLeaseIdentityClaims(t *testing.T) {
	secret := []byte("0123456789abcdef0123456789abcdef")
	client := &Client{
		internalSecret: secret,
		internalTTL:    time.Minute,
	}
	lease, err := NewRunLease(
		"usr_live_1",
		"space_live_1",
		"",
		nil,
		time.Minute,
	)
	if err != nil {
		t.Fatalf("create lease: %v", err)
	}
	ctx, err := client.withInternalAuth(
		context.Background(),
		lease,
		"assistant:conversation:create",
		"request-1",
	)
	if err != nil {
		t.Fatalf("attach internal auth: %v", err)
	}
	md, ok := metadata.FromOutgoingContext(ctx)
	if !ok {
		t.Fatal("internal auth metadata is missing")
	}
	values := md.Get("authorization")
	if len(values) != 1 || !strings.HasPrefix(values[0], "Bearer ") {
		t.Fatalf("unexpected authorization metadata: %v", values)
	}
	claims, err := security.VerifyInternalToken(
		secret,
		strings.TrimPrefix(values[0], "Bearer "),
		"business-api",
		"ai-service",
		30*time.Second,
	)
	if err != nil {
		t.Fatalf("verify internal token: %v", err)
	}
	if claims.UserID != lease.GetUserId() || claims.SpaceID != lease.GetSpaceId() {
		t.Fatalf("identity claims = uid:%q sid:%q", claims.UserID, claims.SpaceID)
	}
	if claims.ConversationID != lease.GetConversationId() {
		t.Fatalf("conversation claim = %q, want %q", claims.ConversationID, lease.GetConversationId())
	}
}
