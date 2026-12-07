package ai

import (
	"context"
	"fmt"
	"io"
	"net"
	"os"
	"testing"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"google.golang.org/grpc"
)

func TestClientPingsLiveServiceWhenConfigured(t *testing.T) {
	address := os.Getenv("AI_SERVICE_GRPC_URL")
	if address == "" {
		t.Skip("AI_SERVICE_GRPC_URL is not set")
	}

	options := make([]grpc.DialOption, 0, 1)
	certPath := os.Getenv("MTLS_CERT_PATH")
	keyPath := os.Getenv("MTLS_KEY_PATH")
	caPath := os.Getenv("MTLS_CA_CERT_PATH")
	if certPath != "" && keyPath != "" && caPath != "" {
		host, _, splitErr := net.SplitHostPort(address)
		if splitErr != nil {
			t.Fatalf("parse AI service address: %v", splitErr)
		}
		option, optionErr := NewMTLSDialOption(certPath, keyPath, caPath, host, "business-api", "ai-service")
		if optionErr != nil {
			t.Fatalf("configure live mTLS: %v", optionErr)
		}
		options = append(options, option)
	}
	client, err := NewClient(address, options...)
	if err != nil {
		t.Fatalf("create live client for %s: %v", address, err)
	}
	defer client.Close()
	internalSecret := os.Getenv("INTERNAL_AUTH_SIGNING_KEY")
	if internalSecret != "" {
		if err := client.ConfigureInternalAuth([]byte(internalSecret), time.Minute); err != nil {
			t.Fatalf("configure live internal auth: %v", err)
		}
	}

	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	assistantResponse, err := client.PingAssistantHarness(ctx, "go-live-assistant")
	if err != nil {
		t.Fatalf("ping live assistant service at %s: %v", address, err)
	}
	if assistantResponse.GetService() != "ai-service" || assistantResponse.GetStatus() != "ok" {
		t.Fatalf("unexpected live assistant response: %+v", assistantResponse)
	}

	inferenceResponse, err := client.PingInference(ctx, "go-live-inference")
	if err != nil {
		t.Fatalf("ping live inference service at %s: %v", address, err)
	}
	if inferenceResponse.GetService() != "ai-service" || inferenceResponse.GetStatus() != "ok" {
		t.Fatalf("unexpected live inference response: %+v", inferenceResponse)
	}

	suffix := time.Now().UTC().UnixNano()
	lease, err := NewRunLease(
		fmt.Sprintf("usr_live_%d", suffix),
		fmt.Sprintf("space_live_%d", suffix),
		"",
		nil,
		time.Minute,
	)
	if err != nil {
		t.Fatalf("create live identity lease: %v", err)
	}
	conversation, err := client.CreateConversation(
		ctx,
		"go-live-create-conversation",
		"live smoke",
		lease,
	)
	if err != nil {
		t.Fatalf("create live assistant conversation: %v", err)
	}
	if conversation.GetSpaceId() != lease.GetSpaceId() {
		t.Fatalf("conversation space = %q, want %q", conversation.GetSpaceId(), lease.GetSpaceId())
	}
	page, err := client.ListConversations(
		ctx,
		"go-live-list-conversations",
		lease.GetSpaceId(),
		"",
		10,
		lease,
	)
	if err != nil {
		t.Fatalf("list live assistant conversations: %v", err)
	}
	if len(page.GetItems()) != 1 || page.GetItems()[0].GetId() != conversation.GetId() {
		t.Fatalf("unexpected live conversation page: %+v", page.GetItems())
	}

	lease.ConversationId = conversation.GetId()
	chatCtx, cancelChat := context.WithTimeout(context.Background(), 90*time.Second)
	defer cancelChat()
	clientMessageID := fmt.Sprintf("go-live-client-message-%d", suffix)
	plan, err := client.ResolveTurn(chatCtx, ResolveTurnRequest{
		RequestID:       fmt.Sprintf("go-live-resolve-turn-%d", suffix),
		ConversationID:  conversation.GetId(),
		ClientMessageID: clientMessageID,
		ProposedRunID:   lease.GetRunId(),
		InputKind:       zhijianv1.InputKind_INPUT_KIND_MESSAGE,
		Lease:           lease,
	})
	if err != nil {
		t.Fatalf("resolve live assistant turn: %v", err)
	}
	if plan.GetLeaseId() != "" {
		lease.LeaseId = plan.GetLeaseId()
	}
	if plan.GetLeaseGeneration() > 0 {
		lease.LeaseGeneration = plan.GetLeaseGeneration()
	}
	if plan.GetRunId() != "" {
		lease.RunId = plan.GetRunId()
	}
	stream, err := client.Chat(chatCtx, ChatRequest{
		RequestID:            fmt.Sprintf("go-live-chat-%d", suffix),
		ConversationID:       conversation.GetId(),
		ClientMessageID:      clientMessageID,
		Content:              "请用一句话回答：1+1 等于多少？",
		ExpectedStateVersion: plan.GetStateVersion(),
		SpaceContext: &zhijianv1.SpaceContext{
			PublicId:    lease.GetSpaceId(),
			DisplayName: "Live smoke space",
		},
		Lease: lease,
	})
	if err != nil {
		t.Fatalf("start live assistant chat: %v", err)
	}
	events := map[string]int{}
	for {
		event, recvErr := stream.Recv()
		if recvErr == io.EOF {
			break
		}
		if recvErr != nil {
			t.Fatalf("receive live assistant event: %v", recvErr)
		}
		events[event.GetEvent()]++
		if event.GetEvent() == "error" {
			t.Fatalf("live assistant returned error: %s: %s", event.GetErrorCode(), event.GetErrorMessage())
		}
	}
	if events["final"] != 1 || events["done"] != 1 {
		t.Fatalf("live assistant terminal events = %+v", events)
	}
}
