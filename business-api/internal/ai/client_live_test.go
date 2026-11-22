package ai

import (
	"context"
	"net"
	"os"
	"testing"
	"time"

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
		option, optionErr := NewMTLSDialOption(certPath, keyPath, caPath, host)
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
}
