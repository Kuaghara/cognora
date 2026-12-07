package grpctransport

import (
	"context"
	"net"
	"testing"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials/insecure"
	healthpb "google.golang.org/grpc/health/grpc_health_v1"
)

func TestHealthAndBusinessToolPingServices(t *testing.T) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer listener.Close()

	server := NewServer()
	server.SetServing(true)
	errCh := make(chan error, 1)
	go func() {
		errCh <- server.Serve(listener)
	}()

	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	connection, err := grpc.NewClient(
		listener.Addr().String(),
		grpc.WithTransportCredentials(insecure.NewCredentials()),
	)
	if err != nil {
		t.Fatalf("create client: %v", err)
	}
	defer connection.Close()

	healthClient := healthpb.NewHealthClient(connection)
	for _, serviceName := range []string{"", businessToolServiceHealthName} {
		response, checkErr := healthClient.Check(
			ctx,
			&healthpb.HealthCheckRequest{Service: serviceName},
		)
		if checkErr != nil {
			t.Fatalf("health check %q: %v", serviceName, checkErr)
		}
		if response.Status != healthpb.HealthCheckResponse_SERVING {
			t.Fatalf("health status %q = %s, want SERVING", serviceName, response.Status)
		}
	}

	pingResponse, err := zhijianv1.NewBusinessToolServiceClient(connection).PingBusinessTool(
		ctx,
		&zhijianv1.PingBusinessToolRequest{RequestId: "test-request"},
	)
	if err != nil {
		t.Fatalf("ping business tool: %v", err)
	}
	if pingResponse.GetRequestId() != "test-request" ||
		pingResponse.GetService() != "business-api" ||
		pingResponse.GetStatus() != "ok" {
		t.Fatalf("unexpected ping response: %+v", pingResponse)
	}

	server.SetServing(false)
	response, err := healthClient.Check(
		ctx,
		&healthpb.HealthCheckRequest{Service: businessToolServiceHealthName},
	)
	if err != nil {
		t.Fatalf("not-serving health check: %v", err)
	}
	if response.Status != healthpb.HealthCheckResponse_NOT_SERVING {
		t.Fatalf("health status = %s, want NOT_SERVING", response.Status)
	}

	server.GracefulStop()
	select {
	case serveErr := <-errCh:
		if serveErr != nil {
			t.Fatalf("serve returned error: %v", serveErr)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("gRPC server did not stop")
	}
}
