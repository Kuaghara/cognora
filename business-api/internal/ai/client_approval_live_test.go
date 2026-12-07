package ai

import (
	"context"
	"net"
	"os"
	"strconv"
	"testing"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"google.golang.org/grpc"
)

func TestClientResolvesLiveApprovalWhenConfigured(t *testing.T) {
	address := os.Getenv("AI_SERVICE_GRPC_URL")
	conversationID := os.Getenv("LIVE_APPROVAL_CONVERSATION_ID")
	runID := os.Getenv("LIVE_APPROVAL_RUN_ID")
	userID := os.Getenv("LIVE_APPROVAL_USER_ID")
	spaceID := os.Getenv("LIVE_APPROVAL_SPACE_ID")
	leaseID := os.Getenv("LIVE_APPROVAL_LEASE_ID")
	generationText := os.Getenv("LIVE_APPROVAL_GENERATION")
	sequenceText := os.Getenv("LIVE_APPROVAL_SEQUENCE")
	if address == "" || conversationID == "" || runID == "" || userID == "" ||
		spaceID == "" || leaseID == "" || generationText == "" || sequenceText == "" {
		t.Skip("live approval environment is not configured")
	}
	generation, err := strconv.ParseInt(generationText, 10, 64)
	if err != nil || generation < 1 {
		t.Fatalf("invalid LIVE_APPROVAL_GENERATION %q", generationText)
	}
	sequence, err := strconv.ParseInt(sequenceText, 10, 32)
	if err != nil || sequence < 1 {
		t.Fatalf("invalid LIVE_APPROVAL_SEQUENCE %q", sequenceText)
	}

	client := newLiveClient(t, address)
	lease := &zhijianv1.RunLease{
		RunId:           runID,
		LeaseId:         leaseID,
		LeaseGeneration: generation,
		UserId:          userID,
		SpaceId:         spaceID,
		ConversationId:  conversationID,
		ExpiresAtUnix:   time.Now().Add(time.Minute).Unix(),
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	plan, err := client.ResolveTurn(ctx, ResolveTurnRequest{
		RequestID:      "go-live-approval-" + strconv.FormatInt(time.Now().UnixNano(), 10),
		ConversationID: conversationID,
		RunID:          runID,
		SequenceNo:     int32(sequence),
		InputKind:      zhijianv1.InputKind_INPUT_KIND_APPROVAL,
		Decision:       zhijianv1.ResumeDecision_RESUME_DECISION_APPROVED,
		Lease:          lease,
	})
	if err != nil {
		t.Fatalf("resolve live approval: %v", err)
	}
	if plan.GetRunId() != runID || plan.GetLeaseGeneration() <= generation {
		t.Fatalf(
			"unexpected approval plan run=%q generation=%d",
			plan.GetRunId(),
			plan.GetLeaseGeneration(),
		)
	}
}

func newLiveClient(t *testing.T, address string) *Client {
	t.Helper()
	options := make([]grpc.DialOption, 0, 1)
	certPath := os.Getenv("MTLS_CERT_PATH")
	keyPath := os.Getenv("MTLS_KEY_PATH")
	caPath := os.Getenv("MTLS_CA_CERT_PATH")
	if certPath != "" && keyPath != "" && caPath != "" {
		host, _, err := net.SplitHostPort(address)
		if err != nil {
			t.Fatalf("parse AI service address: %v", err)
		}
		option, err := NewMTLSDialOption(certPath, keyPath, caPath, host, "business-api", "ai-service")
		if err != nil {
			t.Fatalf("configure live mTLS: %v", err)
		}
		options = append(options, option)
	}
	client, err := NewClient(address, options...)
	if err != nil {
		t.Fatalf("create live client for %s: %v", address, err)
	}
	t.Cleanup(func() { _ = client.Close() })
	internalSecret := os.Getenv("INTERNAL_AUTH_SIGNING_KEY")
	if internalSecret != "" {
		if err := client.ConfigureInternalAuth([]byte(internalSecret), time.Minute); err != nil {
			t.Fatalf("configure live internal auth: %v", err)
		}
	}
	return client
}
