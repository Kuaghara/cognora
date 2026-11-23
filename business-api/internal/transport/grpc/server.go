package grpctransport

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"fmt"
	"net"
	"os"
	"strings"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/util"
	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/credentials"
	"google.golang.org/grpc/health"
	healthpb "google.golang.org/grpc/health/grpc_health_v1"
	"google.golang.org/grpc/metadata"
	"google.golang.org/grpc/status"
)

const businessToolServiceHealthName = "zhijian.v1.BusinessToolService"

// Server owns the internal gRPC transport and scaffold services.
type Server struct {
	grpcServer *grpc.Server
	health     *health.Server
}

// NewServer creates a gRPC server with health and BusinessToolService Ping.
func NewServer() *Server {
	return NewServerWithTools(ToolDependencies{})
}

// NewServerWithTools creates a gRPC server with the business tool dispatcher.
func NewServerWithTools(tools ToolDependencies, serverOptions ...grpc.ServerOption) *Server {
	healthServer := health.NewServer()
	healthServer.SetServingStatus("", healthpb.HealthCheckResponse_NOT_SERVING)
	healthServer.SetServingStatus(
		businessToolServiceHealthName,
		healthpb.HealthCheckResponse_NOT_SERVING,
	)

	grpcServer := grpc.NewServer(serverOptions...)
	healthpb.RegisterHealthServer(grpcServer, healthServer)
	zhijianv1.RegisterBusinessToolServiceServer(grpcServer, &businessToolServer{tools: tools})

	return &Server{
		grpcServer: grpcServer,
		health:     healthServer,
	}
}

// NewMTLSServerOption requires a verified client certificate on every internal
// RPC and restricts it to the configured peer service identity.
func NewMTLSServerOption(
	certPath string,
	keyPath string,
	caPath string,
	ownIdentity string,
	expectedClientIdentity string,
) (grpc.ServerOption, error) {
	certificate, err := security.LoadTLSCertificateWithIdentity(
		certPath,
		keyPath,
		ownIdentity,
	)
	if err != nil {
		return nil, fmt.Errorf("load gRPC server certificate: %w", err)
	}
	caBytes, err := os.ReadFile(caPath)
	if err != nil {
		return nil, fmt.Errorf("read gRPC CA certificate: %w", err)
	}
	clientRoots := x509.NewCertPool()
	if !clientRoots.AppendCertsFromPEM(caBytes) {
		return nil, fmt.Errorf("gRPC CA certificate contains no valid certificates")
	}
	return grpc.Creds(credentials.NewTLS(&tls.Config{
		MinVersion:   tls.VersionTLS12,
		Certificates: []tls.Certificate{certificate},
		ClientAuth:   tls.RequireAndVerifyClientCert,
		ClientCAs:    clientRoots,
		VerifyConnection: func(state tls.ConnectionState) error {
			return security.VerifyVerifiedPeerIdentity(
				state.VerifiedChains,
				expectedClientIdentity,
			)
		},
	})), nil
}

// NewInternalAuthUnaryInterceptor verifies delegated JWT metadata from ai-service.
func NewInternalAuthUnaryInterceptor(secret []byte, clockSkew time.Duration) (grpc.UnaryServerInterceptor, error) {
	if len(secret) < security.MinimumJWTSecretBytes {
		return nil, fmt.Errorf(
			"internal auth secret must contain at least %d bytes",
			security.MinimumJWTSecretBytes,
		)
	}
	return func(
		ctx context.Context,
		request any,
		info *grpc.UnaryServerInfo,
		handler grpc.UnaryHandler,
	) (any, error) {
		if strings.HasPrefix(info.FullMethod, "/grpc.health.") {
			return handler(ctx, request)
		}
		incoming, _ := metadata.FromIncomingContext(ctx)
		raw := ""
		for _, value := range incoming.Get("authorization") {
			parts := strings.Fields(value)
			if len(parts) == 2 && strings.EqualFold(parts[0], "Bearer") {
				raw = parts[1]
				break
			}
		}
		claims, err := security.VerifyInternalToken(
			secret,
			raw,
			"ai-service",
			"business-api",
			clockSkew,
		)
		if err != nil {
			return nil, status.Error(codes.Unauthenticated, err.Error())
		}
		if claims.Scope != "business-tools:execute" {
			return nil, status.Error(codes.PermissionDenied, "internal token scope is invalid")
		}
		return handler(security.WithInternalClaims(ctx, claims), request)
	}, nil
}

// SetServing updates aggregate and scaffold-service health statuses.
func (s *Server) SetServing(serving bool) {
	status := healthpb.HealthCheckResponse_NOT_SERVING
	if serving {
		status = healthpb.HealthCheckResponse_SERVING
	}
	s.health.SetServingStatus("", status)
	s.health.SetServingStatus(businessToolServiceHealthName, status)
}

// Serve starts serving on an already-bound listener.
func (s *Server) Serve(listener net.Listener) error {
	if err := s.grpcServer.Serve(listener); err != nil {
		return fmt.Errorf("serve gRPC: %w", err)
	}
	return nil
}

// GracefulStop waits for in-flight RPCs to complete.
func (s *Server) GracefulStop() {
	s.grpcServer.GracefulStop()
}

// Stop terminates the server immediately.
func (s *Server) Stop() {
	s.grpcServer.Stop()
}

type businessToolServer struct {
	zhijianv1.UnimplementedBusinessToolServiceServer
	tools ToolDependencies
}

func (s *businessToolServer) PingBusinessTool(
	ctx context.Context,
	request *zhijianv1.PingBusinessToolRequest,
) (*zhijianv1.PingBusinessToolResponse, error) {
	requestID := request.GetRequestId()
	if requestID == "" {
		requestID, _ = util.RequestIDFromContext(ctx)
	}
	if requestID == "" {
		requestID = util.NewRequestID()
	}

	return &zhijianv1.PingBusinessToolResponse{
		RequestId: requestID,
		Service:   "business-api",
		Status:    "ok",
	}, nil
}
