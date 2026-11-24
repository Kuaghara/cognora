// Package ai owns the business-api client boundary to ai-service.
package ai

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"fmt"
	"os"
	"strings"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/util"
	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials"
	"google.golang.org/grpc/credentials/insecure"
	"google.golang.org/grpc/metadata"
)

// Client exposes the minimal M1-06 ai-service RPCs over one gRPC connection.
type Client struct {
	connection     *grpc.ClientConn
	assistant      zhijianv1.AssistantHarnessServiceClient
	inference      zhijianv1.InferenceServiceClient
	internalSecret []byte
	internalTTL    time.Duration
}

// NewClient creates a lazy gRPC connection. Unreachable ai-service does not
// prevent business-api startup. Production composition can inject mTLS
// credentials and auth interceptors through options.
func NewClient(address string, options ...grpc.DialOption) (*Client, error) {
	address = strings.TrimSpace(address)
	if address == "" {
		return nil, fmt.Errorf("ai-service gRPC address is required")
	}
	if len(options) == 0 {
		options = []grpc.DialOption{
			grpc.WithTransportCredentials(insecure.NewCredentials()),
		}
	}

	connection, err := grpc.NewClient(address, options...)
	if err != nil {
		return nil, fmt.Errorf("create ai-service gRPC client for %q: %w", address, err)
	}

	return &Client{
		connection: connection,
		assistant:  zhijianv1.NewAssistantHarnessServiceClient(connection),
		inference:  zhijianv1.NewInferenceServiceClient(connection),
	}, nil
}

// ConfigureInternalAuth enables delegated HS256 metadata on every ai-service RPC.
func (c *Client) ConfigureInternalAuth(secret []byte, ttl time.Duration) error {
	if len(secret) < security.MinimumJWTSecretBytes {
		return fmt.Errorf(
			"internal auth secret must contain at least %d bytes",
			security.MinimumJWTSecretBytes,
		)
	}
	if ttl <= 0 {
		return fmt.Errorf("internal auth TTL must be positive")
	}
	c.internalSecret = append([]byte(nil), secret...)
	c.internalTTL = ttl
	return nil
}

// NewMTLSDialOption loads a client certificate, validates its configured
// identity, verifies the peer certificate against the private CA and requires
// the peer leaf identity to match the configured service name.
func NewMTLSDialOption(
	certPath string,
	keyPath string,
	caPath string,
	serverName string,
	ownIdentity string,
	peerIdentity string,
) (grpc.DialOption, error) {
	certificate, err := security.LoadTLSCertificateWithIdentity(
		certPath,
		keyPath,
		ownIdentity,
	)
	if err != nil {
		return nil, fmt.Errorf("load client certificate: %w", err)
	}
	serverName = strings.TrimSpace(serverName)
	if serverName == "" {
		return nil, fmt.Errorf("peer server name is required")
	}
	caBytes, err := os.ReadFile(caPath)
	if err != nil {
		return nil, fmt.Errorf("read CA certificate: %w", err)
	}
	roots := x509.NewCertPool()
	if !roots.AppendCertsFromPEM(caBytes) {
		return nil, fmt.Errorf("CA certificate contains no valid certificates")
	}
	if certificate.Leaf == nil || certificate.Leaf.Subject.CommonName != ownIdentity {
		return nil, fmt.Errorf("loaded client certificate identity is invalid")
	}
	config := &tls.Config{
		MinVersion:   tls.VersionTLS12,
		Certificates: []tls.Certificate{certificate},
		RootCAs:      roots,
		ServerName:   serverName,
		VerifyConnection: func(state tls.ConnectionState) error {
			if len(state.PeerCertificates) == 0 {
				return fmt.Errorf("ai-service TLS peer certificate is missing")
			}
			if len(state.VerifiedChains) == 0 {
				return fmt.Errorf("ai-service TLS peer certificate chain is unverified")
			}
			return security.VerifyVerifiedPeerIdentity(state.VerifiedChains, peerIdentity)
		},
	}
	return grpc.WithTransportCredentials(credentials.NewTLS(config)), nil
}

// PingAssistantHarness checks the AssistantHarnessService scaffold endpoint.
func (c *Client) PingAssistantHarness(
	ctx context.Context,
	requestID string,
) (*zhijianv1.PingAssistantHarnessResponse, error) {
	ctx, err := c.withInternalAuth(ctx, nil, "assistant:ping", requestID)
	if err != nil {
		return nil, err
	}
	response, err := c.assistant.PingAssistantHarness(
		ctx,
		&zhijianv1.PingAssistantHarnessRequest{RequestId: requestIDOrContext(ctx, requestID)},
	)
	if err != nil {
		return nil, fmt.Errorf("ping ai-service assistant harness: %w", err)
	}
	return response, nil
}

// PingInference checks the InferenceService scaffold endpoint.
func (c *Client) PingInference(
	ctx context.Context,
	requestID string,
) (*zhijianv1.PingInferenceResponse, error) {
	ctx, err := c.withInternalAuth(ctx, nil, "inference:ping", requestID)
	if err != nil {
		return nil, err
	}
	response, err := c.inference.PingInference(
		ctx,
		&zhijianv1.PingInferenceRequest{RequestId: requestIDOrContext(ctx, requestID)},
	)
	if err != nil {
		return nil, fmt.Errorf("ping ai-service inference: %w", err)
	}
	return response, nil
}

// Close releases the shared ai-service connection.
func (c *Client) Close() error {
	if c == nil || c.connection == nil {
		return nil
	}
	return c.connection.Close()
}

func requestIDOrContext(ctx context.Context, requestID string) string {
	if requestID != "" {
		return requestID
	}
	if fromContext, ok := util.RequestIDFromContext(ctx); ok {
		return fromContext
	}
	return util.NewRequestID()
}

func (c *Client) withInternalAuth(
	ctx context.Context,
	lease *zhijianv1.RunLease,
	scope string,
	requestID string,
) (context.Context, error) {
	if len(c.internalSecret) == 0 {
		return ctx, nil
	}
	claims := security.InternalClaims{
		Issuer:    "business-api",
		Audience:  "ai-service",
		Subject:   "business-api",
		Scope:     scope,
		RequestID: requestIDOrContext(ctx, requestID),
	}
	if lease != nil {
		claims.Subject = lease.GetUserId()
		claims.UserID = lease.GetUserId()
		claims.SpaceID = lease.GetSpaceId()
		claims.ConversationID = lease.GetConversationId()
		claims.RunID = lease.GetRunId()
		claims.LeaseID = lease.GetLeaseId()
		claims.Generation = lease.GetLeaseGeneration()
		if len(lease.GetAllowedTools()) > 0 {
			claims.AllowedTools = append([]string(nil), lease.GetAllowedTools()...)
		}
	}
	token, err := security.SignInternalToken(c.internalSecret, claims, c.internalTTL)
	if err != nil {
		return nil, err
	}
	return metadata.AppendToOutgoingContext(ctx, "authorization", "Bearer "+token), nil
}
