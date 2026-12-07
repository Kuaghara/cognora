package ai

import (
	"context"
	"errors"
	"fmt"
	"math"
	"strings"
	"time"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/photo"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

var ErrInvalidAIResponse = errors.New("invalid ai response")

// NewPhotoProcessor adapts the shared AI gRPC client to photo.Processor.
func NewPhotoProcessor(client Inference, leaseTTL time.Duration) (photo.Processor, error) {
	if client == nil {
		return nil, errors.New("AI inference client is required")
	}
	if leaseTTL <= 0 {
		return nil, errors.New("photo processor run lease TTL must be positive")
	}
	return &photoProcessor{client: client, leaseTTL: leaseTTL}, nil
}

type photoProcessor struct {
	client   Inference
	leaseTTL time.Duration
}

func (p *photoProcessor) Solve(
	ctx context.Context,
	request photo.SolveAIRequest,
) (photo.SolveAIResult, error) {
	return p.solve(ctx, request, nil)
}

func (p *photoProcessor) SolveStream(
	ctx context.Context,
	request photo.SolveAIRequest,
	emit photo.StreamEmitter,
) (photo.SolveAIResult, error) {
	return p.solve(ctx, request, emit)
}

func (p *photoProcessor) solve(
	ctx context.Context,
	request photo.SolveAIRequest,
	emit photo.StreamEmitter,
) (photo.SolveAIResult, error) {
	lease, err := NewRunLease(
		request.ActorUserID,
		request.SpaceID,
		"",
		nil,
		p.leaseTTL,
	)
	if err != nil {
		return photo.SolveAIResult{}, err
	}
	aiRequest := PhotoSolveRequest{
		RequestID:      request.RequestID,
		ProblemID:      request.ProblemRecordID,
		JudgeSessionID: request.JudgeSessionID,
		Image:          request.Image,
		MIMEType:       request.MimeType,
		ClientOCRText:  request.ClientOCRText,
		Lease:          lease,
	}
	var result *zhijianv1.PhotoSolveResult
	if streaming, ok := p.client.(interface {
		PhotoSolveStream(context.Context, PhotoSolveRequest, FeatureEventHandler) (
			*zhijianv1.PhotoSolveResult,
			error,
		)
	}); ok && emit != nil {
		result, err = streaming.PhotoSolveStream(ctx, aiRequest, photoFeatureHandler(emit))
	} else {
		result, err = p.client.PhotoSolve(ctx, aiRequest)
	}
	if err != nil {
		return photo.SolveAIResult{}, err
	}
	if _, err := time.Parse(time.RFC3339Nano, strings.TrimSpace(result.GetExpiresAt())); err != nil {
		return photo.SolveAIResult{}, fmt.Errorf(
			"photo solve expiresAt %q: %w: %v",
			result.GetExpiresAt(),
			ErrInvalidAIResponse,
			err,
		)
	}
	questionText := strings.TrimSpace(result.GetQuestionText())
	return photo.SolveAIResult{
		RawQuestionText:  questionText,
		QuestionText:     questionText,
		Answer:           result.GetAnswer(),
		Analysis:         result.GetAnalysis(),
		KnowledgeTags:    append([]string(nil), result.GetKnowledgeTags()...),
		JudgeSessionID:   result.GetJudgeSessionId(),
		ResultSource:     photo.ResultSource(result.GetResultSource()),
		CorrectionSource: photo.CorrectionSourceNone,
	}, nil
}

func (p *photoProcessor) RestoreReference(
	ctx context.Context,
	request photo.ReferenceRestore,
) error {
	lease, err := NewRunLease(
		request.ActorUserID,
		request.SpaceID,
		"",
		nil,
		p.leaseTTL,
	)
	if err != nil {
		return err
	}
	restorer, ok := p.client.(PhotoReferenceRestorer)
	if !ok {
		return photo.ErrAIUnavailable
	}
	return restorer.RestorePhotoReference(ctx, RestorePhotoReferenceRequest{
		RequestID:       request.RequestID,
		ProblemRecordID: request.ProblemRecordID,
		JudgeSessionID:  request.JudgeSessionID,
		QuestionText:    request.QuestionText,
		Answer:          request.Answer,
		Analysis:        request.Analysis,
		KnowledgeTags:   append([]string(nil), request.KnowledgeTags...),
		ResultSource:    string(request.ResultSource),
		ExpiresAt:       request.ExpiresAt,
		Lease:           lease,
	})
}
func (p *photoProcessor) LoadReference(
	ctx context.Context,
	request photo.ReferenceRequest,
) (photo.ReferenceResult, error) {
	referenceClient, ok := p.client.(PhotoReferenceInference)
	if !ok {
		return photo.ReferenceResult{}, photo.ErrAIUnavailable
	}
	lease, err := NewRunLease(
		request.ActorUserID,
		request.SpaceID,
		"",
		nil,
		p.leaseTTL,
	)
	if err != nil {
		return photo.ReferenceResult{}, err
	}
	result, err := referenceClient.GetPhotoReference(ctx, PhotoReferenceRequest{
		RequestID:       request.RequestID,
		ProblemRecordID: request.ProblemRecordID,
		JudgeSessionID:  request.JudgeSessionID,
		Lease:           lease,
	})
	if err != nil {
		switch status.Code(err) {
		case codes.NotFound:
			return photo.ReferenceResult{}, errors.Join(photo.ErrReferenceExpired, err)
		case codes.Unavailable, codes.DeadlineExceeded:
			return photo.ReferenceResult{}, errors.Join(photo.ErrAIUnavailable, err)
		default:
			return photo.ReferenceResult{}, err
		}
	}
	return photo.ReferenceResult{
		QuestionText:  result.GetQuestionText(),
		Answer:        result.GetAnswer(),
		Analysis:      result.GetAnalysis(),
		KnowledgeTags: append([]string(nil), result.GetKnowledgeTags()...),
	}, nil
}

func (p *photoProcessor) Judge(
	ctx context.Context,
	request photo.JudgeAIRequest,
) (photo.JudgeAIResult, error) {
	return p.judge(ctx, request, nil)
}

func (p *photoProcessor) JudgeStream(
	ctx context.Context,
	request photo.JudgeAIRequest,
	emit photo.StreamEmitter,
) (photo.JudgeAIResult, error) {
	return p.judge(ctx, request, emit)
}

func (p *photoProcessor) judge(
	ctx context.Context,
	request photo.JudgeAIRequest,
	emit photo.StreamEmitter,
) (photo.JudgeAIResult, error) {
	lease, err := NewRunLease(
		request.ActorUserID,
		request.SpaceID,
		"",
		nil,
		p.leaseTTL,
	)
	if err != nil {
		return photo.JudgeAIResult{}, err
	}
	aiRequest := PhotoJudgeRequest{
		RequestID:      request.RequestID,
		ProblemID:      request.ProblemRecordID,
		JudgeSessionID: request.JudgeSessionID,
		Image:          request.Image,
		MIMEType:       request.MimeType,
		ClientOCRText:  request.ClientOCRText,
		Lease:          lease,
	}
	var result *zhijianv1.PhotoJudgeResult
	if streaming, ok := p.client.(interface {
		PhotoJudgeStream(context.Context, PhotoJudgeRequest, FeatureEventHandler) (
			*zhijianv1.PhotoJudgeResult,
			error,
		)
	}); ok && emit != nil {
		result, err = streaming.PhotoJudgeStream(ctx, aiRequest, photoFeatureHandler(emit))
	} else {
		result, err = p.client.PhotoJudge(ctx, aiRequest)
	}
	if err != nil {
		return photo.JudgeAIResult{}, err
	}
	score := result.GetScore()
	if math.IsNaN(score) || math.IsInf(score, 0) || score < 0 || score > 100 {
		return photo.JudgeAIResult{}, fmt.Errorf("photo judge score %v: %w", score, ErrInvalidAIResponse)
	}
	return photo.JudgeAIResult{
		IsCorrect:     result.GetIsCorrect(),
		Score:         int(math.Round(score)),
		ErrorType:     result.GetErrorType(),
		Explanation:   result.GetExplanation(),
		Analysis:      result.GetAnalysis(),
		KnowledgeTags: append([]string(nil), result.GetKnowledgeTags()...),
		ResultSource:  photo.ResultSource(result.GetResultSource()),
	}, nil
}

func photoFeatureHandler(emit photo.StreamEmitter) FeatureEventHandler {
	return func(event *zhijianv1.FeatureEvent) error {
		return emit(photo.StreamEvent{
			Event: event.GetEvent(),
			Stage: event.GetStage(),
			Field: event.GetField(),
			Delta: event.GetDelta(),
		})
	}
}

var _ photo.Processor = (*photoProcessor)(nil)
var _ photo.ReferenceLoader = (*photoProcessor)(nil)
var _ photo.ReferenceRestorer = (*photoProcessor)(nil)
var _ photo.StreamingProcessor = (*photoProcessor)(nil)
