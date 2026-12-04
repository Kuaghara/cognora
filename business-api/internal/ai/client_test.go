package ai

import (
	"context"
	"errors"
	"io"
	"net"
	"strings"
	"sync"
	"testing"
	"time"

	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/credentials/insecure"
	"google.golang.org/grpc/metadata"
	"google.golang.org/grpc/status"
	"google.golang.org/grpc/test/bufconn"

	cognorav1 "github.com/Kuaghara/cognora/api/proto/gen/go/cognora/v1"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/security"
)

type stubAIServer struct {
	cognorav1.UnimplementedHealthServiceServer
	cognorav1.UnimplementedAssistantHarnessServiceServer
	cognorav1.UnimplementedInferenceServiceServer

	mu            sync.Mutex
	lastAuth      string
	lastReqID     string
	lastJudgeReq  *cognorav1.PhotoJudgeRequest
	streamStopped chan struct{}
}

func (s *stubAIServer) recordMeta(ctx context.Context) {
	md, _ := metadata.FromIncomingContext(ctx)
	s.mu.Lock()
	defer s.mu.Unlock()
	if vals := md.Get("authorization"); len(vals) > 0 {
		s.lastAuth = vals[0]
	}
	if vals := md.Get("x-request-id"); len(vals) > 0 {
		s.lastReqID = vals[0]
	}
}

func (s *stubAIServer) Check(
	ctx context.Context,
	req *cognorav1.CheckRequest,
) (*cognorav1.CheckResponse, error) {
	s.recordMeta(ctx)
	return &cognorav1.CheckResponse{
		Status:  cognorav1.HealthStatus_HEALTH_STATUS_SERVING,
		Service: req.GetService(),
	}, nil
}

func (s *stubAIServer) ExecuteTurn(
	req *cognorav1.ExecuteTurnRequest,
	stream cognorav1.AssistantHarnessService_ExecuteTurnServer,
) error {
	s.recordMeta(stream.Context())
	if err := stream.Send(&cognorav1.HarnessEvent{
		Event:          "delta",
		RequestId:      req.GetRequestId(),
		RunId:          req.GetRunId(),
		Delta:          "hello",
		InputTokens:    100,
		OutputTokens:   20,
		CacheHitTokens: 80,
	}); err != nil {
		return err
	}
	if s.streamStopped != nil {
		<-stream.Context().Done()
		close(s.streamStopped)
		return stream.Context().Err()
	}
	return stream.Send(&cognorav1.HarnessEvent{Event: "done", RunId: req.GetRunId()})
}

func (s *stubAIServer) PhotoJudge(
	req *cognorav1.PhotoJudgeRequest,
	stream cognorav1.InferenceService_PhotoJudgeServer,
) error {
	s.recordMeta(stream.Context())
	s.mu.Lock()
	s.lastJudgeReq = req
	s.mu.Unlock()
	return stream.Send(&cognorav1.FeatureEvent{Event: "done", RequestId: req.GetRequestId()})
}

func (s *stubAIServer) TranscribeAsrStream(
	stream cognorav1.InferenceService_TranscribeAsrStreamServer,
) error {
	s.recordMeta(stream.Context())
	var chunks int
	for {
		msg, err := stream.Recv()
		if errors.Is(err, io.EOF) {
			return stream.Send(&cognorav1.TranscribeAsrStreamResponse{
				Result: &cognorav1.AsrChunk{Sequence: int64(chunks), Text: "ok", IsFinal: true},
			})
		}
		if err != nil {
			return err
		}
		if msg.GetAudioChunk() != nil {
			chunks++
		}
	}
}

func (s *stubAIServer) CorrectText(
	ctx context.Context,
	_ *cognorav1.CorrectTextRequest,
) (*cognorav1.CorrectTextResponse, error) {
	s.recordMeta(ctx)
	return nil, status.Error(codes.FailedPrecondition, "schema validation failed")
}

func (s *stubAIServer) RecognizeOcr(
	ctx context.Context,
	_ *cognorav1.RecognizeOcrRequest,
) (*cognorav1.RecognizeOcrResponse, error) {
	s.recordMeta(ctx)
	return nil, status.Error(codes.ResourceExhausted, "ocr queue full")
}

func startTestClient(t *testing.T, stub *stubAIServer) (*Client, *security.DelegatedAuth) {
	t.Helper()
	lis := bufconn.Listen(1 << 20)
	srv := grpc.NewServer(grpc.MaxRecvMsgSize(12<<20), grpc.MaxSendMsgSize(12<<20))
	cognorav1.RegisterHealthServiceServer(srv, stub)
	cognorav1.RegisterAssistantHarnessServiceServer(srv, stub)
	cognorav1.RegisterInferenceServiceServer(srv, stub)
	go func() { _ = srv.Serve(lis) }()
	t.Cleanup(func() {
		srv.Stop()
		_ = lis.Close()
	})

	auth, err := security.NewDelegatedAuth(security.DelegatedConfig{
		Secret:    []byte("0123456789abcdef0123456789abcdef"),
		Issuer:    "business-api",
		Audience:  "ai-service",
		TTL:       5 * time.Minute,
		ClockSkew: 30 * time.Second,
	})
	if err != nil {
		t.Fatal(err)
	}
	client, err := NewClient(Config{
		Target:        "passthrough:///bufnet",
		Creds:         insecure.NewCredentials(),
		DelegatedAuth: auth,
		DialOptions: []grpc.DialOption{
			grpc.WithContextDialer(func(context.Context, string) (net.Conn, error) {
				return lis.Dial()
			}),
		},
	})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = client.Close() })
	return client, auth
}

func TestNewClientForbidsNilCreds(t *testing.T) {
	if _, err := NewClient(Config{Target: "127.0.0.1:9090"}); err == nil {
		t.Fatalf("expected error when transport credentials are nil")
	}
}

func TestClientAuthInterceptorsAndCalls(t *testing.T) {
	stub := &stubAIServer{}
	client, auth := startTestClient(t, stub)

	ctx := cognorautil.WithRequestID(context.Background(), "req-abc")
	ctx = WithCallAuth(ctx, CallAuth{UserID: "u1", SpaceID: "s1", RunID: "r1"})

	if err := client.CheckHealth(ctx); err != nil {
		t.Fatalf("CheckHealth() error = %v", err)
	}

	var events []HarnessEvent
	err := client.ExecuteTurn(ctx, ExecuteTurnReq{
		RequestID: "req-abc",
		RunID:     "r1",
		TurnMode:  TurnNewMessage,
	}, func(ev HarnessEvent) error {
		events = append(events, ev)
		return nil
	})
	if err != nil || len(events) != 2 || events[0].CacheHitTokens != 80 {
		t.Fatalf("ExecuteTurn() = (%+v, %v)", events, err)
	}

	stub.mu.Lock()
	rawAuth := stub.lastAuth
	reqID := stub.lastReqID
	stub.mu.Unlock()
	if reqID != "req-abc" || !strings.HasPrefix(rawAuth, "Bearer ") {
		t.Fatalf("unexpected outgoing metadata: reqID=%q auth=%q", reqID, rawAuth)
	}
	claims, err := auth.Verify(strings.TrimPrefix(rawAuth, "Bearer "), "business-api", "ai-service")
	if err != nil || claims.Scope != security.ScopeAssistantTurn || claims.UserID != "u1" {
		t.Fatalf("Verify(delegated) = (%+v, %v)", claims, err)
	}

	if err := client.PhotoJudge(ctx, PhotoJudgeReq{
		RequestID:         "req-abc",
		QuestionText:      "2+2=?",
		ReferenceAnswer:   "4",
		ReferenceAnalysis: "sum",
	}, nil); err != nil {
		t.Fatalf("PhotoJudge() error = %v", err)
	}
	if stub.lastJudgeReq == nil || stub.lastJudgeReq.GetReferenceAnswer() != "4" {
		t.Fatalf("PhotoJudge did not pass reference fields: %+v", stub.lastJudgeReq)
	}

	if _, err := client.RecognizeOCR(ctx, OCRReq{RequestID: "req-abc"}); !errors.Is(err, apperr.ErrRateLimited) {
		t.Fatalf("ResourceExhausted mapped to %v, want 4290", err)
	}

	_, schemaErr := client.CorrectText(ctx, CorrectTextReq{RequestID: "req-abc", RawText: "x"})
	var bizErr *apperr.Error
	if !errors.As(schemaErr, &bizErr) || bizErr.Code != apperr.CodeAISchemaInvalid || bizErr.HTTPStatus != 422 {
		t.Fatalf("FailedPrecondition mapped to %v, want 422/4220", schemaErr)
	}
}

func TestStreamCancelAndBiStreamCloseSend(t *testing.T) {
	stopped := make(chan struct{})
	stub := &stubAIServer{streamStopped: stopped}
	client, _ := startTestClient(t, stub)

	stopErr := errors.New("stop early")
	err := client.ExecuteTurn(context.Background(), ExecuteTurnReq{
		RunID:    "r2",
		TurnMode: TurnNewMessage,
	}, func(HarnessEvent) error {
		return stopErr
	})
	if !errors.Is(err, stopErr) {
		t.Fatalf("ExecuteTurn() error = %v, want stopErr", err)
	}
	select {
	case <-stopped:
	case <-time.After(2 * time.Second):
		t.Fatalf("server stream did not cancel after early client return")
	}

	asr, err := client.OpenASRStream(context.Background())
	if err != nil {
		t.Fatalf("OpenASRStream() error = %v", err)
	}
	defer func() { _ = asr.Close() }()
	if err := asr.SendStart(ASRStart{RequestID: "req-1", MimeType: "audio/pcm", Language: "zh"}); err != nil {
		t.Fatalf("SendStart() error = %v", err)
	}
	if err := asr.SendChunk("req-1", []byte("pcm")); err != nil {
		t.Fatalf("SendChunk() error = %v", err)
	}
	if err := asr.Finish("req-1"); err != nil {
		t.Fatalf("Finish() error = %v", err)
	}
	chunk, err := asr.Recv()
	if err != nil || !chunk.IsFinal || chunk.Sequence != 1 {
		t.Fatalf("Recv() = (%+v, %v)", chunk, err)
	}
}
