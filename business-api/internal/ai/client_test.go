package ai

import (
	"context"
	"net"
	"testing"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

func TestClientPingsAssistantAndInference(t *testing.T) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer listener.Close()

	server := grpc.NewServer()
	zhijianv1.RegisterAssistantHarnessServiceServer(server, assistantPingServer{})
	zhijianv1.RegisterInferenceServiceServer(server, inferencePingServer{})
	serveErrors := make(chan error, 1)
	go func() {
		serveErrors <- server.Serve(listener)
	}()

	client, err := NewClient(listener.Addr().String())
	if err != nil {
		t.Fatalf("create client: %v", err)
	}
	defer client.Close()

	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()

	assistantResponse, err := client.PingAssistantHarness(ctx, "go-test-request")
	if err != nil {
		t.Fatalf("ping assistant: %v", err)
	}
	if assistantResponse.GetRequestId() != "go-test-request" ||
		assistantResponse.GetService() != "ai-service" {
		t.Fatalf("unexpected assistant response: %+v", assistantResponse)
	}

	inferenceResponse, err := client.PingInference(ctx, "")
	if err != nil {
		t.Fatalf("ping inference: %v", err)
	}
	if inferenceResponse.GetRequestId() == "" ||
		inferenceResponse.GetService() != "ai-service" {
		t.Fatalf("unexpected inference response: %+v", inferenceResponse)
	}

	server.GracefulStop()
	select {
	case serveErr := <-serveErrors:
		if serveErr != nil {
			t.Fatalf("serve returned error: %v", serveErr)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("gRPC server did not stop")
	}
}

func TestClientReportsUnavailableService(t *testing.T) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	address := listener.Addr().String()
	if err := listener.Close(); err != nil {
		t.Fatalf("close listener: %v", err)
	}

	client, err := NewClient(address)
	if err != nil {
		t.Fatalf("create client: %v", err)
	}
	defer client.Close()

	ctx, cancel := context.WithTimeout(context.Background(), 300*time.Millisecond)
	defer cancel()
	_, err = client.PingAssistantHarness(ctx, "unavailable-test")
	if status.Code(err) != codes.Unavailable {
		t.Fatalf("error code = %s, want Unavailable; error: %v", status.Code(err), err)
	}
}

type assistantPingServer struct {
	zhijianv1.UnimplementedAssistantHarnessServiceServer
}

func (assistantPingServer) PingAssistantHarness(
	_ context.Context,
	request *zhijianv1.PingAssistantHarnessRequest,
) (*zhijianv1.PingAssistantHarnessResponse, error) {
	return &zhijianv1.PingAssistantHarnessResponse{
		RequestId: request.GetRequestId(),
		Service:   "ai-service",
		Status:    "ok",
	}, nil
}

type inferencePingServer struct {
	zhijianv1.UnimplementedInferenceServiceServer
}

func (inferencePingServer) PingInference(
	_ context.Context,
	request *zhijianv1.PingInferenceRequest,
) (*zhijianv1.PingInferenceResponse, error) {
	return &zhijianv1.PingInferenceResponse{
		RequestId: request.GetRequestId(),
		Service:   "ai-service",
		Status:    "ok",
	}, nil
}
