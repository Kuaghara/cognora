package ai

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/recommendation"
)

var _ recommendation.Generator = (*RecommendationGenerator)(nil)

// RecommendationGenerator implements the shared recommendation generation boundary.
type RecommendationGenerator struct {
	client *Client
	ttl    time.Duration
}

// NewRecommendationGenerator creates an ai-service-backed recommendation adapter.
func NewRecommendationGenerator(client *Client, ttl time.Duration) (*RecommendationGenerator, error) {
	if client == nil {
		return nil, errors.New("AI client is required")
	}
	if ttl <= 0 {
		return nil, errors.New("run lease TTL must be positive")
	}
	return &RecommendationGenerator{client: client, ttl: ttl}, nil
}

func (g *RecommendationGenerator) Generate(
	ctx context.Context,
	request recommendation.GenerateRequest,
) ([]recommendation.Item, error) {
	lease, err := NewRunLease(
		request.ActorUserID,
		request.SpaceID,
		"",
		nil,
		g.ttl,
	)
	if err != nil {
		return nil, err
	}
	response, err := g.client.GenerateRecommendations(ctx, GenerateRecommendationsRequest{
		KnowledgeTags: request.KnowledgeTags,
		Count:         int32(request.Count),
		Source:        request.Source,
		Lease:         lease,
	})
	if err != nil {
		return nil, err
	}
	items := make([]recommendation.Item, 0, len(response.GetItems()))
	for _, draft := range response.GetItems() {
		if strings.TrimSpace(draft.GetQuestion()) == "" ||
			strings.TrimSpace(draft.GetAnswerText()) == "" {
			return nil, errors.New("ai-service returned an invalid recommendation")
		}
		items = append(items, recommendation.Item{
			Question:      draft.GetQuestion(),
			AnswerText:    draft.GetAnswerText(),
			KnowledgeTags: append([]string(nil), draft.GetKnowledgeTags()...),
			KnowledgeTag:  firstTag(draft.GetKnowledgeTags()),
			Reason:        draft.GetReason(),
			Priority:      int(draft.GetPriority()),
			Source:        response.GetSource(),
		})
	}
	if len(items) != request.Count {
		return nil, fmt.Errorf(
			"ai-service returned %d recommendations, want %d",
			len(items),
			request.Count,
		)
	}
	return items, nil
}

func firstTag(tags []string) string {
	for _, tag := range tags {
		if value := strings.TrimSpace(tag); value != "" {
			return value
		}
	}
	return ""
}
