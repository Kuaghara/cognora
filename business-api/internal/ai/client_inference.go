package ai

import (
	"context"
	"errors"
	"fmt"
	"io"
	"strings"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"google.golang.org/grpc"
	"google.golang.org/protobuf/encoding/protojson"
)

var (
	// ErrRemoteTerminal identifies a terminal FeatureEvent error/cancelled event.
	ErrRemoteTerminal = errors.New("ai-service stream terminated")
	// ErrRemoteCancelled identifies a cancelled FeatureEvent when the local
	// context is still active.
	ErrRemoteCancelled = errors.New("ai-service stream was cancelled")
	// ErrMissingFinal identifies a stream that reached EOF/done without a final
	// structured result event.
	ErrMissingFinal = errors.New("ai-service stream ended without final event")
)

// RemoteStreamError is a terminal error carried by a FeatureEvent.
type RemoteStreamError struct {
	Code    string
	Message string
}

func (e *RemoteStreamError) Error() string {
	message := strings.TrimSpace(e.Message)
	if message == "" {
		message = "ai-service returned a terminal error"
	}
	if code := strings.TrimSpace(e.Code); code != "" {
		return fmt.Sprintf("%s: %s", code, message)
	}
	return message
}

// Unwrap lets callers use errors.Is(err, ErrRemoteTerminal).
func (e *RemoteStreamError) Unwrap() error { return ErrRemoteTerminal }

// OcrRequest is the unary OCR input sent to InferenceService.RecognizeOcr.
type OcrRequest struct {
	RequestID string
	Image     []byte
	MIMEType  string
	Lease     *zhijianv1.RunLease
}

// AsrRequest is the unary ASR input sent to InferenceService.TranscribeAsr.
type AsrRequest struct {
	RequestID  string
	Audio      []byte
	MIMEType   string
	Language   string
	SampleRate *int32
	Channels   *int32
	Lease      *zhijianv1.RunLease
}

// ASRStreamOpenRequest contains metadata and authority for one realtime ASR stream.
type ASRStreamOpenRequest struct {
	RequestID  string
	MIMEType   string
	Language   string
	SampleRate *int32
	Channels   *int32
	Lease      *zhijianv1.RunLease
}

// ASRStreamChunk is one partial or final transcription result.
type ASRStreamChunk struct {
	Sequence   int64
	Text       string
	Confidence float64
	StartMS    int64
	EndMS      int64
	IsFinal    bool
}

// ASRStreamSession sends audio chunks and receives incremental transcript results.
type ASRStreamSession interface {
	SendAudio([]byte) error
	Finish() error
	Recv() (ASRStreamChunk, error)
	Close()
}

// ASRStreamingInference is implemented by clients that support realtime ASR.
type ASRStreamingInference interface {
	OpenASRStream(context.Context, ASRStreamOpenRequest) (ASRStreamSession, error)
}

// PhotoSolveRequest is the streaming photo-solve input.
type PhotoSolveRequest struct {
	RequestID      string
	ProblemID      string
	JudgeSessionID string
	Image          []byte
	MIMEType       string
	ClientOCRText  string
	Lease          *zhijianv1.RunLease
}

// PhotoJudgeRequest is the streaming optional-answer judge input.
type PhotoJudgeRequest struct {
	RequestID      string
	ProblemID      string
	JudgeSessionID string
	Image          []byte
	MIMEType       string
	ClientOCRText  string
	Lease          *zhijianv1.RunLease
}

// PhotoReferenceRequest asks ai-service to read one TTL-bound reference solution.
type PhotoReferenceRequest struct {
	RequestID       string
	ProblemRecordID string
	JudgeSessionID  string
	Lease           *zhijianv1.RunLease
}

// PhotoReferenceInference is the optional unary capability used only for
// idempotent PhotoSolve replay after business_db snapshots were redacted.
type PhotoReferenceInference interface {
	GetPhotoReference(context.Context, PhotoReferenceRequest) (*zhijianv1.PhotoReferenceResult, error)
}

// RestorePhotoReferenceRequest seeds ai-redis from a previously exported
// temporary solution while a business_db snapshot is being redacted.
type RestorePhotoReferenceRequest struct {
	RequestID       string
	ProblemRecordID string
	JudgeSessionID  string
	QuestionText    string
	Answer          string
	Analysis        string
	KnowledgeTags   []string
	ResultSource    string
	ExpiresAt       time.Time
	Lease           *zhijianv1.RunLease
}

// PhotoReferenceRestorer is used only by the startup data migration. It does
// not expose reference content to clients and remains scoped by RunLease.
type PhotoReferenceRestorer interface {
	RestorePhotoReference(context.Context, RestorePhotoReferenceRequest) error
}

// ReciteReviewRequest is the streaming semantic-review input.
type ReciteReviewRequest struct {
	RequestID          string
	ReciteRecordID     string
	TargetText         string
	ASRText            string
	ASRConfidence      float64
	DeterministicScore float64
	ComparisonJSON     string
	Lease              *zhijianv1.RunLease
}

// Inference is the subset of the AI client consumed by feature adapters.
type Inference interface {
	RecognizeOcr(context.Context, OcrRequest) (*zhijianv1.RecognizeOcrResponse, error)
	TranscribeAsr(context.Context, AsrRequest) (*zhijianv1.TranscribeAsrResponse, error)
	PhotoSolve(context.Context, PhotoSolveRequest) (*zhijianv1.PhotoSolveResult, error)
	PhotoJudge(context.Context, PhotoJudgeRequest) (*zhijianv1.PhotoJudgeResult, error)
	ReciteReview(context.Context, ReciteReviewRequest) (*zhijianv1.ReciteReviewResult, error)
}

var _ Inference = (*Client)(nil)

// RecognizeOcr performs one unary OCR inference call.
func (c *Client) RecognizeOcr(
	ctx context.Context,
	request OcrRequest,
) (*zhijianv1.RecognizeOcrResponse, error) {
	ctx, err := c.withInternalAuth(ctx, request.Lease, "inference:ocr", request.RequestID)
	if err != nil {
		return nil, err
	}
	response, err := c.inference.RecognizeOcr(ctx, &zhijianv1.RecognizeOcrRequest{
		RequestId:  requestIDOrContext(ctx, request.RequestID),
		ImageBytes: append([]byte(nil), request.Image...),
		MimeType:   request.MIMEType,
		Lease:      request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("recognize OCR: %w", err)
	}
	return response, nil
}

// TranscribeAsr performs one unary ASR inference call.
func (c *Client) TranscribeAsr(
	ctx context.Context,
	request AsrRequest,
) (*zhijianv1.TranscribeAsrResponse, error) {
	ctx, err := c.withInternalAuth(ctx, request.Lease, "inference:asr", request.RequestID)
	if err != nil {
		return nil, err
	}
	response, err := c.inference.TranscribeAsr(ctx, &zhijianv1.TranscribeAsrRequest{
		RequestId:    requestIDOrContext(ctx, request.RequestID),
		AudioBytes:   append([]byte(nil), request.Audio...),
		MimeType:     request.MIMEType,
		Language:     request.Language,
		SampleRateHz: request.SampleRate,
		Channels:     request.Channels,
		Lease:        request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("transcribe ASR: %w", err)
	}
	return response, nil
}

// OpenASRStream starts a bidirectional ASR stream.
func (c *Client) OpenASRStream(
	ctx context.Context,
	request ASRStreamOpenRequest,
) (ASRStreamSession, error) {
	streamCtx, cancel := context.WithCancel(ctx)
	ctx, err := c.withInternalAuth(
		streamCtx,
		request.Lease,
		"inference:asr-stream",
		request.RequestID,
	)
	if err != nil {
		cancel()
		return nil, err
	}
	stream, err := c.inference.TranscribeAsrStream(ctx)
	if err != nil {
		cancel()
		return nil, fmt.Errorf("open ASR stream: %w", err)
	}
	if err := stream.Send(&zhijianv1.TranscribeAsrStreamRequest{
		RequestId: requestIDOrContext(ctx, request.RequestID),
		Payload: &zhijianv1.TranscribeAsrStreamRequest_Start{
			Start: &zhijianv1.AsrStreamStart{
				MimeType:     request.MIMEType,
				Language:     request.Language,
				SampleRateHz: request.SampleRate,
				Channels:     request.Channels,
				Lease:        request.Lease,
			},
		},
	}); err != nil {
		cancel()
		return nil, fmt.Errorf("start ASR stream: %w", err)
	}
	return &asrStreamSession{
		stream: stream,
		cancel: cancel,
	}, nil
}

type asrStreamSession struct {
	stream grpc.BidiStreamingClient[
		zhijianv1.TranscribeAsrStreamRequest,
		zhijianv1.TranscribeAsrStreamResponse,
	]
	cancel context.CancelFunc
}

func (s *asrStreamSession) SendAudio(audio []byte) error {
	if len(audio) == 0 {
		return nil
	}
	if err := s.stream.Send(&zhijianv1.TranscribeAsrStreamRequest{
		Payload: &zhijianv1.TranscribeAsrStreamRequest_AudioChunk{
			AudioChunk: append([]byte(nil), audio...),
		},
	}); err != nil {
		return fmt.Errorf("send ASR audio chunk: %w", err)
	}
	return nil
}

func (s *asrStreamSession) Finish() error {
	if err := s.stream.Send(&zhijianv1.TranscribeAsrStreamRequest{
		Payload: &zhijianv1.TranscribeAsrStreamRequest_Finish{Finish: true},
	}); err != nil {
		return fmt.Errorf("finish ASR stream: %w", err)
	}
	if err := s.stream.CloseSend(); err != nil {
		return fmt.Errorf("close ASR stream send side: %w", err)
	}
	return nil
}

func (s *asrStreamSession) Recv() (ASRStreamChunk, error) {
	result, err := s.stream.Recv()
	if err != nil {
		return ASRStreamChunk{}, err
	}
	chunk := result.GetResult()
	if chunk == nil {
		return ASRStreamChunk{}, fmt.Errorf("ASR stream returned an empty result")
	}
	return ASRStreamChunk{
		Sequence:   chunk.GetSequence(),
		Text:       chunk.GetText(),
		Confidence: chunk.GetConfidence(),
		StartMS:    chunk.GetStartMs(),
		EndMS:      chunk.GetEndMs(),
		IsFinal:    chunk.GetIsFinal(),
	}, nil
}

func (s *asrStreamSession) Close() {
	s.cancel()
}

// PhotoSolve consumes the server stream until its final structured result.
func (c *Client) PhotoSolve(
	ctx context.Context,
	request PhotoSolveRequest,
) (*zhijianv1.PhotoSolveResult, error) {
	return c.photoSolve(ctx, request, nil)
}

// PhotoSolveStream is the native streaming variant used by public SSE.
func (c *Client) PhotoSolveStream(
	ctx context.Context,
	request PhotoSolveRequest,
	handle FeatureEventHandler,
) (*zhijianv1.PhotoSolveResult, error) {
	return c.photoSolve(ctx, request, handle)
}

func (c *Client) photoSolve(
	ctx context.Context,
	request PhotoSolveRequest,
	handle FeatureEventHandler,
) (*zhijianv1.PhotoSolveResult, error) {
	ctx, err := c.withInternalAuth(ctx, request.Lease, "inference:photo-solve", request.RequestID)
	if err != nil {
		return nil, err
	}
	stream, err := c.inference.PhotoSolve(ctx, &zhijianv1.PhotoSolveRequest{
		RequestId:       requestIDOrContext(ctx, request.RequestID),
		ProblemRecordId: request.ProblemID,
		JudgeSessionId:  request.JudgeSessionID,
		ImageBytes:      append([]byte(nil), request.Image...),
		MimeType:        request.MIMEType,
		ClientOcrText:   request.ClientOCRText,
		Lease:           request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("start photo solve stream: %w", err)
	}

	result := &zhijianv1.PhotoSolveResult{}
	if err := receiveFinalEventWithHandler(ctx, stream, "photo solve", func(payload string) error {
		return (protojson.UnmarshalOptions{DiscardUnknown: false}).Unmarshal([]byte(payload), result)
	}, handle); err != nil {
		return nil, err
	}
	return result, nil
}

// PhotoJudge consumes the server stream until its final structured result.
func (c *Client) PhotoJudge(
	ctx context.Context,
	request PhotoJudgeRequest,
) (*zhijianv1.PhotoJudgeResult, error) {
	return c.photoJudge(ctx, request, nil)
}

// PhotoJudgeStream is the native streaming variant used by public SSE.
func (c *Client) PhotoJudgeStream(
	ctx context.Context,
	request PhotoJudgeRequest,
	handle FeatureEventHandler,
) (*zhijianv1.PhotoJudgeResult, error) {
	return c.photoJudge(ctx, request, handle)
}

func (c *Client) photoJudge(
	ctx context.Context,
	request PhotoJudgeRequest,
	handle FeatureEventHandler,
) (*zhijianv1.PhotoJudgeResult, error) {
	ctx, err := c.withInternalAuth(ctx, request.Lease, "inference:photo-judge", request.RequestID)
	if err != nil {
		return nil, err
	}
	stream, err := c.inference.PhotoJudge(ctx, &zhijianv1.PhotoJudgeRequest{
		RequestId:       requestIDOrContext(ctx, request.RequestID),
		ProblemRecordId: request.ProblemID,
		JudgeSessionId:  request.JudgeSessionID,
		ImageBytes:      append([]byte(nil), request.Image...),
		MimeType:        request.MIMEType,
		ClientOcrText:   request.ClientOCRText,
		Lease:           request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("start photo judge stream: %w", err)
	}

	result := &zhijianv1.PhotoJudgeResult{}
	if err := receiveFinalEventWithHandler(ctx, stream, "photo judge", func(payload string) error {
		return (protojson.UnmarshalOptions{DiscardUnknown: false}).Unmarshal([]byte(payload), result)
	}, handle); err != nil {
		return nil, err
	}
	return result, nil
}

// RestorePhotoReference writes one TTL-bound temporary solution into ai-redis.
func (c *Client) RestorePhotoReference(
	ctx context.Context,
	request RestorePhotoReferenceRequest,
) error {
	ctx, err := c.withInternalAuth(
		ctx,
		request.Lease,
		"inference:photo-reference",
		request.RequestID,
	)
	if err != nil {
		return err
	}
	if request.ExpiresAt.IsZero() {
		return fmt.Errorf("restore photo reference: expiresAt is required")
	}
	response, err := c.inference.RestorePhotoReference(ctx, &zhijianv1.RestorePhotoReferenceRequest{
		RequestId:       requestIDOrContext(ctx, request.RequestID),
		ProblemRecordId: request.ProblemRecordID,
		JudgeSessionId:  request.JudgeSessionID,
		QuestionText:    request.QuestionText,
		Answer:          request.Answer,
		Analysis:        request.Analysis,
		KnowledgeTags:   append([]string(nil), request.KnowledgeTags...),
		ResultSource:    request.ResultSource,
		ExpiresAtUnix:   request.ExpiresAt.UTC().Unix(),
		Lease:           request.Lease,
	})
	if err != nil {
		return fmt.Errorf("restore photo reference: %w", err)
	}
	if !response.GetRestored() {
		return fmt.Errorf("restore photo reference: ai-service did not acknowledge restore")
	}
	return nil
}

// GetPhotoReference reads a temporary reference solution from ai-redis.
func (c *Client) GetPhotoReference(
	ctx context.Context,
	request PhotoReferenceRequest,
) (*zhijianv1.PhotoReferenceResult, error) {
	ctx, err := c.withInternalAuth(ctx, request.Lease, "inference:photo-reference", request.RequestID)
	if err != nil {
		return nil, err
	}
	result, err := c.inference.GetPhotoReference(ctx, &zhijianv1.GetPhotoReferenceRequest{
		RequestId:       requestIDOrContext(ctx, request.RequestID),
		ProblemRecordId: request.ProblemRecordID,
		JudgeSessionId:  request.JudgeSessionID,
		Lease:           request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("get photo reference: %w", err)
	}
	return result, nil
}

// ReciteReview consumes the server stream until its final structured result.
func (c *Client) ReciteReview(
	ctx context.Context,
	request ReciteReviewRequest,
) (*zhijianv1.ReciteReviewResult, error) {
	return c.reciteReview(ctx, request, nil)
}

// ReciteReviewStream is the native streaming variant used by public SSE.
func (c *Client) ReciteReviewStream(
	ctx context.Context,
	request ReciteReviewRequest,
	handle FeatureEventHandler,
) (*zhijianv1.ReciteReviewResult, error) {
	return c.reciteReview(ctx, request, handle)
}

func (c *Client) reciteReview(
	ctx context.Context,
	request ReciteReviewRequest,
	handle FeatureEventHandler,
) (*zhijianv1.ReciteReviewResult, error) {
	comparisonJSON := strings.TrimSpace(request.ComparisonJSON)
	if comparisonJSON == "" {
		comparisonJSON = "{}"
	}
	ctx, err := c.withInternalAuth(
		ctx,
		request.Lease,
		"inference:recite-review",
		request.RequestID,
	)
	if err != nil {
		return nil, err
	}
	stream, err := c.inference.ReciteReview(ctx, &zhijianv1.ReciteReviewRequest{
		RequestId:          requestIDOrContext(ctx, request.RequestID),
		ReciteRecordId:     request.ReciteRecordID,
		TargetText:         request.TargetText,
		AsrText:            request.ASRText,
		AsrConfidence:      request.ASRConfidence,
		DeterministicScore: request.DeterministicScore,
		ComparisonJson:     comparisonJSON,
		Lease:              request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("start recite review stream: %w", err)
	}

	result := &zhijianv1.ReciteReviewResult{}
	if err := receiveFinalEventWithHandler(ctx, stream, "recite review", func(payload string) error {
		return (protojson.UnmarshalOptions{DiscardUnknown: false}).Unmarshal([]byte(payload), result)
	}, handle); err != nil {
		return nil, err
	}
	return result, nil
}

type featureEventStream interface {
	Recv() (*zhijianv1.FeatureEvent, error)
}

// FeatureEventHandler receives non-terminal FeatureEvents in wire order.
type FeatureEventHandler func(*zhijianv1.FeatureEvent) error

func receiveFinalEvent(
	ctx context.Context,
	stream featureEventStream,
	operation string,
	decode func(string) error,
) error {
	return receiveFinalEventWithHandler(ctx, stream, operation, decode, nil)
}

func receiveFinalEventWithHandler(
	ctx context.Context,
	stream featureEventStream,
	operation string,
	decode func(string) error,
	handle FeatureEventHandler,
) error {
	for {
		event, err := stream.Recv()
		if err != nil {
			if ctxErr := ctx.Err(); ctxErr != nil {
				return ctxErr
			}
			if errors.Is(err, io.EOF) {
				return fmt.Errorf("%s: %w", operation, ErrMissingFinal)
			}
			return fmt.Errorf("receive %s event: %w", operation, err)
		}

		switch strings.TrimSpace(event.GetEvent()) {
		case "final":
			payload := strings.TrimSpace(event.GetResultJson())
			if payload == "" {
				return fmt.Errorf("%s: final event has empty result_json: %w", operation, ErrMissingFinal)
			}
			if err := decode(payload); err != nil {
				return fmt.Errorf("%s: decode final result: %w", operation, err)
			}
			return nil
		case "error":
			return &RemoteStreamError{
				Code:    event.GetErrorCode(),
				Message: event.GetErrorMessage(),
			}
		case "cancelled":
			if ctxErr := ctx.Err(); ctxErr != nil {
				return ctxErr
			}
			return fmt.Errorf("%s: %w", operation, ErrRemoteCancelled)
		case "done":
			return fmt.Errorf("%s: %w", operation, ErrMissingFinal)
		default:
			if handle != nil {
				if err := handle(event); err != nil {
					return err
				}
			}
		}
	}
}
