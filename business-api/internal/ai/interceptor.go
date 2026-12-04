package ai

import (
	"context"

	"google.golang.org/grpc"
	"google.golang.org/grpc/metadata"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/security"
)

const (
	metaAuthHeader = "authorization"
	metaRequestID  = "x-request-id"
	healthMethod   = "/cognora.v1.HealthService/Check"
)

type callAuthKey struct{}

var methodScopes = map[string]string{
	"/cognora.v1.AssistantHarnessService/PingAssistantHarness":    security.ScopeAssistantPing,
	"/cognora.v1.AssistantHarnessService/ExecuteTurn":             security.ScopeAssistantTurn,
	"/cognora.v1.AssistantHarnessService/InterpretReport":         security.ScopeReportInterpret,
	"/cognora.v1.AssistantHarnessService/GenerateRecommendations": security.ScopeRecGenerate,
	"/cognora.v1.AssistantHarnessService/QuickReaderChat":         security.ScopeReaderQuickChat,
	"/cognora.v1.AssistantHarnessService/CorrectText":             security.ScopeCorrectText,
	"/cognora.v1.InferenceService/PingInference":                  security.ScopeInferencePing,
	"/cognora.v1.InferenceService/RecognizeOcr":                   security.ScopeInferenceOCR,
	"/cognora.v1.InferenceService/TranscribeAsr":                  security.ScopeInferenceASR,
	"/cognora.v1.InferenceService/TranscribeAsrStream":            security.ScopeInferenceASRStream,
	"/cognora.v1.InferenceService/PhotoSolve":                     security.ScopePhotoSolve,
	"/cognora.v1.InferenceService/PhotoJudge":                     security.ScopePhotoJudge,
	"/cognora.v1.InferenceService/ReciteReview":                   security.ScopeReciteReview,
}

// WithCallAuth 为单次 gRPC 调用绑定委托用户/空间/运行上下文，由拦截器统一签发 JWT。
func WithCallAuth(ctx context.Context, auth CallAuth) context.Context {
	return context.WithValue(ctx, callAuthKey{}, auth)
}

func callAuthFrom(ctx context.Context) CallAuth {
	if ctx == nil {
		return CallAuth{}
	}
	auth, _ := ctx.Value(callAuthKey{}).(CallAuth)
	return auth
}

func unaryAuthInterceptor(auth *security.DelegatedAuth) grpc.UnaryClientInterceptor {
	return func(
		ctx context.Context,
		method string,
		req, reply any,
		cc *grpc.ClientConn,
		invoker grpc.UnaryInvoker,
		opts ...grpc.CallOption,
	) error {
		outCtx, err := attachOutgoingMeta(ctx, method, auth)
		if err != nil {
			return err
		}
		return invoker(outCtx, method, req, reply, cc, opts...)
	}
}

func streamAuthInterceptor(auth *security.DelegatedAuth) grpc.StreamClientInterceptor {
	return func(
		ctx context.Context,
		desc *grpc.StreamDesc,
		cc *grpc.ClientConn,
		method string,
		streamer grpc.Streamer,
		opts ...grpc.CallOption,
	) (grpc.ClientStream, error) {
		outCtx, err := attachOutgoingMeta(ctx, method, auth)
		if err != nil {
			return nil, err
		}
		return streamer(outCtx, desc, cc, method, opts...)
	}
}

func attachOutgoingMeta(
	ctx context.Context,
	method string,
	auth *security.DelegatedAuth,
) (context.Context, error) {
	reqID := cognorautil.RequestIDFrom(ctx)
	if reqID == "" {
		reqID = cognorautil.NewPrefixedID("req")
	}
	pairs := []string{metaRequestID, reqID}

	if method != healthMethod && auth != nil {
		info := callAuthFrom(ctx)
		scope := info.Scope
		if scope == "" {
			scope = methodScopes[method]
		}
		tok, err := auth.Sign(security.DelegatedClaims{
			Scope:          scope,
			UserID:         info.UserID,
			SpaceID:        info.SpaceID,
			ConversationID: info.ConversationID,
			RunID:          info.RunID,
			AllowedTools:   info.AllowedTools,
			RequestID:      reqID,
		})
		if err != nil {
			return nil, err
		}
		pairs = append(pairs, metaAuthHeader, "Bearer "+tok)
	}
	return metadata.AppendToOutgoingContext(ctx, pairs...), nil
}
