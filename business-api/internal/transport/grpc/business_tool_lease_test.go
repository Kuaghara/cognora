package grpctransport

import (
	"context"
	"encoding/json"
	"testing"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/idempotency"
	"github.com/Kuaghara/complection/business-api/internal/security"
)

func TestValidateBusinessToolLease(t *testing.T) {
	claim := security.InternalClaims{
		UserID:         "USER00000000000000000000001",
		SpaceID:        "SPACE0000000000000000000001",
		ConversationID: "CONV00000000000000000000001",
		RunID:          "RUN000000000000000000000001",
		LeaseID:        "LEASE0000000000000000000001",
		Generation:     2,
	}
	ctx := security.WithInternalClaims(context.Background(), claim)
	lease := &zhijianv1.RunLease{
		RunId:           claim.RunID,
		LeaseId:         claim.LeaseID,
		LeaseGeneration: claim.Generation,
		UserId:          claim.UserID,
		SpaceId:         claim.SpaceID,
		ConversationId:  claim.ConversationID,
		AllowedTools:    []string{"plan_query", "plan_generate"},
		ExpiresAtUnix:   time.Now().Add(time.Minute).Unix(),
	}
	if err := validateBusinessToolLease(ctx, "plan_query", lease); err != nil {
		t.Fatalf("allowed tool rejected: %v", err)
	}
	if err := validateBusinessToolLease(ctx, "plan_create", lease); err != nil {
		t.Fatalf("approved plan create rejected: %v", err)
	}
	if err := validateBusinessToolLease(ctx, "plan_delete_confirm", lease); err == nil {
		t.Fatal("unauthorized destructive tool was accepted")
	}
}

func TestValidateBusinessToolLeaseRejectsExpiredAndMismatchedClaims(t *testing.T) {
	claim := security.InternalClaims{
		UserID:     "USER00000000000000000000001",
		SpaceID:    "SPACE0000000000000000000001",
		RunID:      "RUN000000000000000000000001",
		LeaseID:    "LEASE0000000000000000000001",
		Generation: 1,
	}
	ctx := security.WithInternalClaims(context.Background(), claim)
	lease := &zhijianv1.RunLease{
		RunId:           claim.RunID,
		LeaseId:         claim.LeaseID,
		LeaseGeneration: claim.Generation,
		UserId:          claim.UserID,
		SpaceId:         claim.SpaceID,
		AllowedTools:    []string{"plan_query"},
		ExpiresAtUnix:   time.Now().Add(-time.Minute).Unix(),
	}
	if err := validateBusinessToolLease(ctx, "plan_query", lease); err == nil {
		t.Fatal("expired lease was accepted")
	}
	lease.ExpiresAtUnix = time.Now().Add(time.Minute).Unix()
	lease.LeaseGeneration++
	if err := validateBusinessToolLease(ctx, "plan_query", lease); err == nil {
		t.Fatal("lease generation mismatch was accepted")
	}
}

func TestBusinessToolArgumentsHashIsCanonical(t *testing.T) {
	first, err := businessToolArgumentsHash(`{"range":"THIS_WEEK","limit":20}`)
	if err != nil {
		t.Fatal(err)
	}
	second, err := businessToolArgumentsHash("{\n  \"limit\": 20,\n  \"range\": \"THIS_WEEK\"\n}")
	if err != nil {
		t.Fatal(err)
	}
	if first != second || !validBusinessToolHash(first) {
		t.Fatalf("hashes = %q / %q", first, second)
	}
	if _, err := businessToolArgumentsHash(`{"x":1} {"y":2}`); err == nil {
		t.Fatal("trailing JSON was accepted")
	}
	if _, err := businessToolArgumentsHash(`{"x":`); err == nil {
		t.Fatal("malformed JSON was accepted")
	}
}

func TestBusinessToolIdempotencyPolicyAndReplay(t *testing.T) {
	if !businessToolRequiresIdempotency("plan_update") ||
		!businessToolRequiresIdempotency("plan_create") {
		t.Fatal("write tool did not require idempotency")
	}
	if businessToolRequiresIdempotency("plan_query") {
		t.Fatal("read tool unexpectedly required idempotency")
	}
	body, err := json.Marshal(businessToolReplaySnapshot{
		ResultJSON: `{"planPublicId":"PLAN00000000000000000000001"}`,
	})
	if err != nil {
		t.Fatal(err)
	}
	replayed, err := replayBusinessToolResponse(
		"req-replay",
		&idempotency.Snapshot{Body: body},
	)
	if err != nil {
		t.Fatal(err)
	}
	if replayed.GetRequestId() != "req-replay" ||
		replayed.GetResultJson() != `{"planPublicId":"PLAN00000000000000000000001"}` {
		t.Fatalf("replayed = %#v", replayed)
	}
}
