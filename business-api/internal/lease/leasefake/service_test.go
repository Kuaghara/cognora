package leasefake

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/lease"
)

func TestLeaseGenerationAndRevocation(t *testing.T) {
	service := New()
	record := lease.Record{
		RunID:          "run-1",
		LeaseID:        "lease-1",
		Generation:     1,
		UserPublicID:   "user-1",
		SpacePublicID:  "space-1",
		ConversationID: "conversation-1",
		ExpiresAt:      time.Now().Add(time.Minute),
	}
	if err := service.Register(context.Background(), record); err != nil {
		t.Fatalf("register lease: %v", err)
	}
	if err := service.Validate(context.Background(), record); err != nil {
		t.Fatalf("validate lease: %v", err)
	}

	next := record
	next.LeaseID = "lease-2"
	next.Generation = 2
	if err := service.Register(context.Background(), next); err != nil {
		t.Fatalf("rotate lease: %v", err)
	}
	if err := service.Validate(context.Background(), record); !errors.Is(err, lease.ErrInactive) {
		t.Fatalf("old generation error = %v", err)
	}
	if err := service.Validate(context.Background(), next); err != nil {
		t.Fatalf("new generation rejected: %v", err)
	}

	if err := service.Revoke(context.Background(), next.RunID, next.Generation); err != nil {
		t.Fatalf("revoke lease: %v", err)
	}
	if err := service.Validate(context.Background(), next); !errors.Is(err, lease.ErrInactive) {
		t.Fatalf("revoked lease error = %v", err)
	}
}
