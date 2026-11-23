package ai

import (
	"context"
	"errors"
	"net"
	"strings"
	"testing"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/photo"
	"github.com/Kuaghara/complection/business-api/internal/recite"
	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/credentials/insecure"
	"google.golang.org/grpc/status"
	"google.golang.org/grpc/test/bufconn"
)

func TestClientUnaryInferenceSuccess(t *testing.T) {
	captured := make(chan *zhijianv1.RecognizeOcrRequest, 1)
	server := &inferenceTestServer{
		recognizeOCR: func(_ context.Context, request *zhijianv1.RecognizeOcrRequest) (*zhijianv1.RecognizeOcrResponse, error) {
			captured <- request
			return &zhijianv1.RecognizeOcrResponse{
				RequestId:  request.GetRequestId(),
				Engine:     "rapidocr",
				Text:       "求 x+1",
				Confidence: 0.98,
			}, nil
		},
		transcribeASR: func(_ context.Context, request *zhijianv1.TranscribeAsrRequest) (*zhijianv1.TranscribeAsrResponse, error) {
			return &zhijianv1.TranscribeAsrResponse{
				RequestId: request.GetRequestId(),
				Engine:    "sensevoice",
				Text:      "先天下之忧而忧",
			}, nil
		},
	}
	client := newBufconnClient(t, server)
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()

	recognized, err := client.RecognizeOcr(ctx, OcrRequest{
		RequestID: "ocr-1",
		Image:     []byte("image"),
		MIMEType:  "image/png",
	})
	if err != nil {
		t.Fatalf("recognize OCR: %v", err)
	}
	if recognized.GetText() != "求 x+1" || recognized.GetEngine() != "rapidocr" {
		t.Fatalf("unexpected OCR response: %+v", recognized)
	}
	request := <-captured
	if request.GetRequestId() != "ocr-1" || string(request.GetImageBytes()) != "image" || request.GetMimeType() != "image/png" {
		t.Fatalf("unexpected OCR request: %+v", request)
	}

	transcribed, err := client.TranscribeAsr(ctx, AsrRequest{
		RequestID: "asr-1",
		Audio:     []byte("audio"),
		MIMEType:  "audio/wav",
		Language:  "zh-CN",
	})
	if err != nil {
		t.Fatalf("transcribe ASR: %v", err)
	}
	if transcribed.GetText() != "先天下之忧而忧" || transcribed.GetEngine() != "sensevoice" {
		t.Fatalf("unexpected ASR response: %+v", transcribed)
	}
}

func TestClientStreamingInferenceSuccess(t *testing.T) {
	server := &inferenceTestServer{}
	server.photoSolve = sendEvents(
		&zhijianv1.FeatureEvent{Event: "progress", Stage: "ocr"},
		&zhijianv1.FeatureEvent{
			Event:      "final",
			ResultJson: `{"questionText":"1+1","answer":"2","analysis":"加法","knowledgeTags":["算术"],"judgeSessionId":"JUDGE0000000000000000000001","expiresAt":"2030-01-02T03:04:05Z","resultSource":"SERVER_AI"}`,
		},
	)
	server.photoJudge = sendEvents(&zhijianv1.FeatureEvent{
		Event:      "final",
		ResultJson: `{"isCorrect":true,"score":100,"errorType":"NONE","explanation":"正确","analysis":"过程一致","knowledgeTags":["算术"],"resultSource":"SERVER_AI"}`,
	})
	server.reciteReview = sendEvents(&zhijianv1.FeatureEvent{
		Event:      "final",
		ResultJson: `{"suggestion":"注意第二句","suggestionSource":"SERVER_AI","missingWords":["而"],"wrongWords":[],"lowConfidenceWords":[]}`,
	})
	client := newBufconnClient(t, server)
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()

	solved, err := client.PhotoSolve(ctx, PhotoSolveRequest{RequestID: "solve-1", ProblemID: "PROBLEM0000000000000000001"})
	if err != nil {
		t.Fatalf("photo solve: %v", err)
	}
	if solved.GetQuestionText() != "1+1" || solved.GetAnswer() != "2" || solved.GetJudgeSessionId() == "" {
		t.Fatalf("unexpected solve result: %+v", solved)
	}

	judged, err := client.PhotoJudge(ctx, PhotoJudgeRequest{RequestID: "judge-1", JudgeSessionID: solved.GetJudgeSessionId()})
	if err != nil {
		t.Fatalf("photo judge: %v", err)
	}
	if !judged.GetIsCorrect() || judged.GetScore() != 100 {
		t.Fatalf("unexpected judge result: %+v", judged)
	}

	reviewed, err := client.ReciteReview(ctx, ReciteReviewRequest{
		RequestID:      "review-1",
		TargetText:     "先天下之忧而忧",
		ASRText:        "先天下之忧",
		ASRConfidence:  0.9,
		ComparisonJSON: `{"accuracy":88}`,
	})
	if err != nil {
		t.Fatalf("recite review: %v", err)
	}
	if reviewed.GetSuggestion() != "注意第二句" || len(reviewed.GetMissingWords()) != 1 {
		t.Fatalf("unexpected review result: %+v", reviewed)
	}
}

func TestClientPhotoReferenceAndExpiryMapping(t *testing.T) {
	server := &inferenceTestServer{
		getPhotoReference: func(
			_ context.Context,
			request *zhijianv1.GetPhotoReferenceRequest,
		) (*zhijianv1.PhotoReferenceResult, error) {
			return &zhijianv1.PhotoReferenceResult{
				RequestId:      request.GetRequestId(),
				JudgeSessionId: request.GetJudgeSessionId(),
				QuestionText:   "求 x+1",
				Answer:         "x+1",
				Analysis:       "合并同类项",
				KnowledgeTags:  []string{"代数"},
				ResultSource:   "SERVER_AI",
			}, nil
		},
	}
	client := newBufconnClient(t, server)
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()

	reference, err := client.GetPhotoReference(ctx, PhotoReferenceRequest{
		RequestID:       "reference-1",
		ProblemRecordID: "PROBLEM0000000000000000001",
		JudgeSessionID:  "JUDGE0000000000000000000001",
	})
	if err != nil {
		t.Fatalf("GetPhotoReference() error = %v", err)
	}
	if reference.GetQuestionText() != "求 x+1" || reference.GetAnswer() != "x+1" {
		t.Fatalf("unexpected reference: %+v", reference)
	}

	server.getPhotoReference = func(
		context.Context,
		*zhijianv1.GetPhotoReferenceRequest,
	) (*zhijianv1.PhotoReferenceResult, error) {
		return nil, status.Error(codes.NotFound, "expired")
	}
	processor, err := NewPhotoProcessor(client, time.Minute)
	if err != nil {
		t.Fatalf("NewPhotoProcessor() error = %v", err)
	}
	loader, ok := processor.(photo.ReferenceLoader)
	if !ok {
		t.Fatal("photo processor does not implement ReferenceLoader")
	}
	if _, err := loader.LoadReference(ctx, photo.ReferenceRequest{
		RequestID:       "reference-expired",
		ProblemRecordID: "PROBLEM0000000000000000001",
		JudgeSessionID:  "JUDGE0000000000000000000001",
		ActorUserID:     "USER00000000000000000000001",
		SpaceID:         "SPACE0000000000000000000001",
	}); !errors.Is(err, photo.ErrReferenceExpired) {
		t.Fatalf("LoadReference() error = %v, want ErrReferenceExpired", err)
	}
}

func TestClientStreamingForwardsNonTerminalEvents(t *testing.T) {
	server := &inferenceTestServer{}
	server.photoSolve = sendEvents(
		&zhijianv1.FeatureEvent{Event: "progress", Stage: "ocr"},
		&zhijianv1.FeatureEvent{
			Event: "delta",
			Stage: "answer",
			Field: "analysis",
			Delta: "加法",
		},
		&zhijianv1.FeatureEvent{
			Event:      "final",
			ResultJson: `{"questionText":"1+1","answer":"2","analysis":"加法","knowledgeTags":["算术"],"judgeSessionId":"JUDGE0000000000000000000001","expiresAt":"2030-01-02T03:04:05Z","resultSource":"SERVER_AI"}`,
		},
	)
	server.reciteReview = sendEvents(
		&zhijianv1.FeatureEvent{Event: "progress", Stage: "review"},
		&zhijianv1.FeatureEvent{
			Event: "delta",
			Stage: "review",
			Field: "suggestion",
			Delta: "注意停顿",
		},
		&zhijianv1.FeatureEvent{
			Event:      "final",
			ResultJson: `{"suggestion":"注意停顿","suggestionSource":"SERVER_AI","missingWords":[],"wrongWords":[],"lowConfidenceWords":[]}`,
		},
	)
	client := newBufconnClient(t, server)
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()

	var photoEvents []*zhijianv1.FeatureEvent
	if _, err := client.PhotoSolveStream(
		ctx,
		PhotoSolveRequest{RequestID: "stream-photo"},
		func(event *zhijianv1.FeatureEvent) error {
			photoEvents = append(photoEvents, event)
			return nil
		},
	); err != nil {
		t.Fatalf("PhotoSolveStream() error = %v", err)
	}
	if len(photoEvents) != 2 ||
		photoEvents[0].GetStage() != "ocr" ||
		photoEvents[1].GetDelta() != "加法" {
		t.Fatalf("photo events = %#v", photoEvents)
	}

	var reviewEvents []*zhijianv1.FeatureEvent
	if _, err := client.ReciteReviewStream(
		ctx,
		ReciteReviewRequest{RequestID: "stream-review"},
		func(event *zhijianv1.FeatureEvent) error {
			reviewEvents = append(reviewEvents, event)
			return nil
		},
	); err != nil {
		t.Fatalf("ReciteReviewStream() error = %v", err)
	}
	if len(reviewEvents) != 2 || reviewEvents[1].GetField() != "suggestion" {
		t.Fatalf("review events = %#v", reviewEvents)
	}
}

func TestClientStreamingTerminalAndNoFinalFailures(t *testing.T) {
	testCases := []struct {
		name  string
		event *zhijianv1.FeatureEvent
		check func(error) bool
	}{
		{
			name: "error terminal",
			event: &zhijianv1.FeatureEvent{
				Event:        "error",
				ErrorCode:    "MODEL_FAILED",
				ErrorMessage: "model failed",
			},
			check: func(err error) bool { return errors.Is(err, ErrRemoteTerminal) },
		},
		{
			name:  "cancelled terminal",
			event: &zhijianv1.FeatureEvent{Event: "cancelled"},
			check: func(err error) bool { return errors.Is(err, ErrRemoteCancelled) },
		},
		{
			name:  "done without final",
			event: &zhijianv1.FeatureEvent{Event: "done"},
			check: func(err error) bool { return errors.Is(err, ErrMissingFinal) },
		},
		{
			name:  "eof without final",
			event: &zhijianv1.FeatureEvent{Event: "progress"},
			check: func(err error) bool { return errors.Is(err, ErrMissingFinal) },
		},
	}

	calls := []struct {
		name string
		call func(context.Context, *Client) (any, error)
		set  func(*inferenceTestServer, func(grpc.ServerStreamingServer[zhijianv1.FeatureEvent]) error)
	}{
		{
			name: "photo solve",
			call: func(ctx context.Context, client *Client) (any, error) {
				return client.PhotoSolve(ctx, PhotoSolveRequest{RequestID: "solve-failure"})
			},
			set: func(server *inferenceTestServer, stream func(grpc.ServerStreamingServer[zhijianv1.FeatureEvent]) error) {
				server.photoSolve = stream
			},
		},
		{
			name: "photo judge",
			call: func(ctx context.Context, client *Client) (any, error) {
				return client.PhotoJudge(ctx, PhotoJudgeRequest{RequestID: "judge-failure"})
			},
			set: func(server *inferenceTestServer, stream func(grpc.ServerStreamingServer[zhijianv1.FeatureEvent]) error) {
				server.photoJudge = stream
			},
		},
		{
			name: "recite review",
			call: func(ctx context.Context, client *Client) (any, error) {
				return client.ReciteReview(ctx, ReciteReviewRequest{RequestID: "review-failure"})
			},
			set: func(server *inferenceTestServer, stream func(grpc.ServerStreamingServer[zhijianv1.FeatureEvent]) error) {
				server.reciteReview = stream
			},
		},
	}

	for _, call := range calls {
		for _, testCase := range testCases {
			t.Run(call.name+"/"+testCase.name, func(t *testing.T) {
				server := &inferenceTestServer{}
				call.set(server, sendEvents(testCase.event))
				client := newBufconnClient(t, server)
				ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
				defer cancel()

				_, err := call.call(ctx, client)
				if err == nil || !testCase.check(err) {
					t.Fatalf("error = %v, want matching terminal failure", err)
				}
			})
		}
	}
}

func TestClientPreservesUnavailableStatus(t *testing.T) {
	unavailable := status.Error(codes.Unavailable, "ai-service unavailable")
	server := &inferenceTestServer{
		recognizeOCR: func(context.Context, *zhijianv1.RecognizeOcrRequest) (*zhijianv1.RecognizeOcrResponse, error) {
			return nil, unavailable
		},
	}
	server.photoSolve = func(grpc.ServerStreamingServer[zhijianv1.FeatureEvent]) error {
		return unavailable
	}
	client := newBufconnClient(t, server)
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()

	if _, err := client.RecognizeOcr(ctx, OcrRequest{RequestID: "ocr-unavailable"}); status.Code(err) != codes.Unavailable {
		t.Fatalf("unary status = %s, want Unavailable; error: %v", status.Code(err), err)
	}
	if _, err := client.PhotoSolve(ctx, PhotoSolveRequest{RequestID: "solve-unavailable"}); status.Code(err) != codes.Unavailable {
		t.Fatalf("stream status = %s, want Unavailable; error: %v", status.Code(err), err)
	}
}

func TestPhotoAndReciteAdaptersMapResults(t *testing.T) {
	server := &inferenceTestServer{}
	server.photoSolve = sendEvents(&zhijianv1.FeatureEvent{
		Event:      "final",
		ResultJson: `{"questionText":"求 x+1","answer":"x+1","analysis":"合并同类项","knowledgeTags":["代数"],"judgeSessionId":"JUDGE0000000000000000000001","expiresAt":"2030-01-02T03:04:05Z","resultSource":"SERVER_AI"}`,
	})
	server.photoJudge = sendEvents(&zhijianv1.FeatureEvent{
		Event:      "final",
		ResultJson: `{"isCorrect":false,"score":70,"errorType":"MISSING_STEP","explanation":"缺少步骤","analysis":"过程不完整","knowledgeTags":["代数"],"resultSource":"SERVER_AI"}`,
	})
	server.reciteReview = sendEvents(&zhijianv1.FeatureEvent{
		Event:      "final",
		ResultJson: `{"suggestion":"注意漏字","suggestionSource":"SERVER_AI","missingWords":["忧"],"wrongWords":[],"lowConfidenceWords":[]}`,
	})
	client := newBufconnClient(t, server)
	processor, err := NewPhotoProcessor(client, time.Minute)
	if err != nil {
		t.Fatalf("create photo processor: %v", err)
	}
	reviewer, err := NewReciteReviewer(client)
	if err != nil {
		t.Fatalf("create recite reviewer: %v", err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()

	solved, err := processor.Solve(ctx, photo.SolveAIRequest{
		RequestID:       "adapter-solve",
		ProblemRecordID: "PROBLEM0000000000000000001",
		JudgeSessionID:  "JUDGE0000000000000000000001",
		ActorUserID:     "USER00000000000000000000001",
		SpaceID:         "SPACE0000000000000000000001",
		ClientOCRText:   "求 x+1",
	})
	if err != nil {
		t.Fatalf("adapter solve: %v", err)
	}
	if solved.QuestionText != "求 x+1" || solved.RawQuestionText != "求 x+1" || solved.JudgeSessionID != "JUDGE0000000000000000000001" {
		t.Fatalf("unexpected adapted solve: %+v", solved)
	}
	if solved.ResultSource != photo.ResultSourceServerAI || solved.CorrectionSource != photo.CorrectionSourceNone {
		t.Fatalf("unexpected solve source: %+v", solved)
	}

	judged, err := processor.Judge(ctx, photo.JudgeAIRequest{
		RequestID:       "adapter-judge",
		ProblemRecordID: "PROBLEM0000000000000000001",
		JudgeSessionID:  "JUDGE0000000000000000000001",
		ActorUserID:     "USER00000000000000000000001",
		SpaceID:         "SPACE0000000000000000000001",
		ClientOCRText:   "x+1",
	})
	if err != nil {
		t.Fatalf("adapter judge: %v", err)
	}
	if judged.IsCorrect || judged.Score != 70 || judged.ErrorType != "MISSING_STEP" {
		t.Fatalf("unexpected adapted judge: %+v", judged)
	}

	reviewed, err := reviewer.Review(ctx, recite.ReviewRequest{
		SessionID:          "SESSION00000000000000000001",
		ArticlePublicID:    "ARTICLE00000000000000000001",
		TargetText:         "先天下之忧而忧",
		ASRText:            "先天下之忧",
		ASRConfidence:      0.91,
		DeterministicScore: 88,
	})
	if err != nil {
		t.Fatalf("adapter recite review: %v", err)
	}
	if reviewed.Suggestion != "注意漏字" || len(reviewed.MissingWords) != 1 {
		t.Fatalf("unexpected adapted review: %+v", reviewed)
	}
}

func TestUnavailableTranscriberFailsClosed(t *testing.T) {
	transcriber := NewUnavailableTranscriber()
	_, err := transcriber.Finalize(context.Background(), "SESSION00000000000000000001")
	if !errors.Is(err, recite.ErrASRUnavailable) {
		t.Fatalf("error = %v, want ErrASRUnavailable", err)
	}
	if !strings.Contains(err.Error(), "not connected") {
		t.Fatalf("error = %v, want explicit disconnected message", err)
	}
	if err := transcriber.Cancel(context.Background(), "SESSION00000000000000000001"); err != nil {
		t.Fatalf("cancel: %v", err)
	}
}

func newBufconnClient(t *testing.T, service zhijianv1.InferenceServiceServer) *Client {
	t.Helper()
	listener := bufconn.Listen(1024 * 1024)
	server := grpc.NewServer()
	zhijianv1.RegisterInferenceServiceServer(server, service)
	go func() {
		_ = server.Serve(listener)
	}()
	t.Cleanup(func() {
		server.Stop()
		_ = listener.Close()
	})

	client, err := NewClient(
		"passthrough:///bufnet",
		grpc.WithTransportCredentials(insecure.NewCredentials()),
		grpc.WithContextDialer(func(context.Context, string) (net.Conn, error) {
			return listener.Dial()
		}),
	)
	if err != nil {
		t.Fatalf("create bufconn client: %v", err)
	}
	t.Cleanup(func() { _ = client.Close() })
	return client
}

type inferenceTestServer struct {
	zhijianv1.UnimplementedInferenceServiceServer
	recognizeOCR      func(context.Context, *zhijianv1.RecognizeOcrRequest) (*zhijianv1.RecognizeOcrResponse, error)
	transcribeASR     func(context.Context, *zhijianv1.TranscribeAsrRequest) (*zhijianv1.TranscribeAsrResponse, error)
	photoSolve        func(grpc.ServerStreamingServer[zhijianv1.FeatureEvent]) error
	getPhotoReference func(context.Context, *zhijianv1.GetPhotoReferenceRequest) (*zhijianv1.PhotoReferenceResult, error)
	photoJudge        func(grpc.ServerStreamingServer[zhijianv1.FeatureEvent]) error
	reciteReview      func(grpc.ServerStreamingServer[zhijianv1.FeatureEvent]) error
}

func (s *inferenceTestServer) RecognizeOcr(
	ctx context.Context,
	request *zhijianv1.RecognizeOcrRequest,
) (*zhijianv1.RecognizeOcrResponse, error) {
	if s.recognizeOCR != nil {
		return s.recognizeOCR(ctx, request)
	}
	return &zhijianv1.RecognizeOcrResponse{RequestId: request.GetRequestId()}, nil
}

func (s *inferenceTestServer) TranscribeAsr(
	ctx context.Context,
	request *zhijianv1.TranscribeAsrRequest,
) (*zhijianv1.TranscribeAsrResponse, error) {
	if s.transcribeASR != nil {
		return s.transcribeASR(ctx, request)
	}
	return &zhijianv1.TranscribeAsrResponse{RequestId: request.GetRequestId()}, nil
}

func (s *inferenceTestServer) PhotoSolve(
	_ *zhijianv1.PhotoSolveRequest,
	stream grpc.ServerStreamingServer[zhijianv1.FeatureEvent],
) error {
	if s.photoSolve != nil {
		return s.photoSolve(stream)
	}
	return sendEvents(&zhijianv1.FeatureEvent{
		Event:      "final",
		ResultJson: `{"questionText":"q","answer":"a","analysis":"n","knowledgeTags":["t"],"judgeSessionId":"JUDGE0000000000000000000001","expiresAt":"2030-01-02T03:04:05Z","resultSource":"SERVER_AI"}`,
	})(stream)
}

func (s *inferenceTestServer) GetPhotoReference(
	ctx context.Context,
	request *zhijianv1.GetPhotoReferenceRequest,
) (*zhijianv1.PhotoReferenceResult, error) {
	if s.getPhotoReference != nil {
		return s.getPhotoReference(ctx, request)
	}
	return &zhijianv1.PhotoReferenceResult{
		RequestId:      request.GetRequestId(),
		JudgeSessionId: request.GetJudgeSessionId(),
		QuestionText:   "q",
		Answer:         "a",
		Analysis:       "n",
		KnowledgeTags:  []string{"t"},
		ResultSource:   "SERVER_AI",
	}, nil
}

func (s *inferenceTestServer) PhotoJudge(
	_ *zhijianv1.PhotoJudgeRequest,
	stream grpc.ServerStreamingServer[zhijianv1.FeatureEvent],
) error {
	if s.photoJudge != nil {
		return s.photoJudge(stream)
	}
	return sendEvents(&zhijianv1.FeatureEvent{
		Event:      "final",
		ResultJson: `{"isCorrect":true,"score":100,"errorType":"NONE","explanation":"e","analysis":"a","knowledgeTags":["t"],"resultSource":"SERVER_AI"}`,
	})(stream)
}

func (s *inferenceTestServer) ReciteReview(
	_ *zhijianv1.ReciteReviewRequest,
	stream grpc.ServerStreamingServer[zhijianv1.FeatureEvent],
) error {
	if s.reciteReview != nil {
		return s.reciteReview(stream)
	}
	return sendEvents(&zhijianv1.FeatureEvent{
		Event:      "final",
		ResultJson: `{"suggestion":"s","suggestionSource":"SERVER_AI","missingWords":[],"wrongWords":[],"lowConfidenceWords":[]}`,
	})(stream)
}

func sendEvents(events ...*zhijianv1.FeatureEvent) func(grpc.ServerStreamingServer[zhijianv1.FeatureEvent]) error {
	return func(stream grpc.ServerStreamingServer[zhijianv1.FeatureEvent]) error {
		for _, event := range events {
			if err := stream.Send(event); err != nil {
				return err
			}
		}
		return nil
	}
}
