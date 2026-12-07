package grpctransport

import (
	"context"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/security"
	"google.golang.org/grpc"
	"google.golang.org/grpc/metadata"
)

func TestInternalAuthInterceptorAcceptsDelegatedBusinessToolToken(t *testing.T) {
	secret := []byte("0123456789abcdef0123456789abcdef")
	interceptor, err := NewInternalAuthUnaryInterceptor(secret, 30*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	token, err := security.SignInternalToken(secret, security.InternalClaims{
		Issuer:    "ai-service",
		Audience:  "business-api",
		Subject:   "ai-service",
		Scope:     "business-tools:execute",
		RequestID: "request-1",
	}, time.Minute)
	if err != nil {
		t.Fatal(err)
	}
	ctx := metadata.NewIncomingContext(
		context.Background(),
		metadata.Pairs("authorization", "Bearer "+token),
	)
	called := false
	_, err = interceptor(
		ctx,
		"request",
		&grpc.UnaryServerInfo{FullMethod: "/zhijian.v1.BusinessToolService/ExecuteBusinessTool"},
		func(context.Context, any) (any, error) {
			called = true
			return "ok", nil
		},
	)
	if err != nil || !called {
		t.Fatalf("interceptor rejected valid token: called=%v err=%v", called, err)
	}
}

func TestInternalAuthInterceptorRejectsMissingToken(t *testing.T) {
	secret := []byte("0123456789abcdef0123456789abcdef")
	interceptor, err := NewInternalAuthUnaryInterceptor(secret, 30*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	_, err = interceptor(
		context.Background(),
		"request",
		&grpc.UnaryServerInfo{FullMethod: "/zhijian.v1.BusinessToolService/ExecuteBusinessTool"},
		func(context.Context, any) (any, error) {
			t.Fatal("handler must not run without a token")
			return nil, nil
		},
	)
	if err == nil {
		t.Fatal("expected missing token rejection")
	}
}
