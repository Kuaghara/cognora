package ai

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/recite"
)

// NewReciteReviewer adapts the shared AI gRPC client to recite.Reviewer.
func NewReciteReviewer(client Inference) (recite.Reviewer, error) {
	if client == nil {
		return nil, errors.New("AI inference client is required")
	}
	return &reciteReviewer{client: client}, nil
}

type reciteReviewer struct {
	client Inference
}

func (r *reciteReviewer) Review(
	ctx context.Context,
	request recite.ReviewRequest,
) (recite.ReviewResult, error) {
	return r.review(ctx, request, nil)
}

func (r *reciteReviewer) ReviewStream(
	ctx context.Context,
	request recite.ReviewRequest,
	emit recite.StreamEmitter,
) (recite.ReviewResult, error) {
	return r.review(ctx, request, emit)
}

func (r *reciteReviewer) review(
	ctx context.Context,
	request recite.ReviewRequest,
	emit recite.StreamEmitter,
) (recite.ReviewResult, error) {
	comparisonJSON, err := json.Marshal(request.Comparison)
	if err != nil {
		return recite.ReviewResult{}, fmt.Errorf("encode recite comparison: %w", err)
	}
	aiRequest := ReciteReviewRequest{
		RequestID:          request.SessionID,
		ReciteRecordID:     request.ArticlePublicID,
		TargetText:         request.TargetText,
		ASRText:            request.ASRText,
		ASRConfidence:      request.ASRConfidence,
		DeterministicScore: request.DeterministicScore,
		ComparisonJSON:     string(comparisonJSON),
	}
	var result *zhijianv1.ReciteReviewResult
	if streaming, ok := r.client.(interface {
		ReciteReviewStream(context.Context, ReciteReviewRequest, FeatureEventHandler) (
			*zhijianv1.ReciteReviewResult,
			error,
		)
	}); ok && emit != nil {
		result, err = streaming.ReciteReviewStream(ctx, aiRequest, reciteFeatureHandler(emit))
	} else {
		result, err = r.client.ReciteReview(ctx, aiRequest)
	}
	if err != nil {
		return recite.ReviewResult{}, err
	}
	return recite.ReviewResult{
		Suggestion:         result.GetSuggestion(),
		MissingWords:       append([]string(nil), result.GetMissingWords()...),
		WrongWords:         append([]string(nil), result.GetWrongWords()...),
		LowConfidenceWords: append([]string(nil), result.GetLowConfidenceWords()...),
	}, nil
}

func reciteFeatureHandler(emit recite.StreamEmitter) FeatureEventHandler {
	return func(event *zhijianv1.FeatureEvent) error {
		return emit(recite.StreamEvent{
			Event: event.GetEvent(),
			Stage: event.GetStage(),
			Field: event.GetField(),
			Delta: event.GetDelta(),
		})
	}
}

var _ recite.Reviewer = (*reciteReviewer)(nil)
var _ recite.StreamingReviewer = (*reciteReviewer)(nil)
