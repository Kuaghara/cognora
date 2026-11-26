package recommendation

import (
	"context"
	"time"
)

const (
	MinItemsPerRequest = 1
	MaxItemsPerRequest = 5
	KeepPerSpace       = 50
	MinPriority        = 1
	MaxPriority        = 5
	idempotencyTTL     = 24 * time.Hour
	idempotencyMethod  = "POST"
	idempotencyPath    = "/api/recommendations/generate"
)

type Item struct {
	PublicID      string
	GroupID       string
	UserID        string
	SpaceID       string
	KnowledgeTag  string
	KnowledgeTags []string
	Question      string
	AnswerText    string
	Reason        string
	Priority      int
	Source        string
	CreatedAt     time.Time
}

type GenerateInput struct {
	KnowledgeTags  []string
	Count          int
	IdempotencyKey string
	Source         string
}

type GenerateResult struct {
	GroupID           string
	Items             []Item
	DeduplicatedCount int
}

type Generator interface {
	Generate(ctx context.Context, request GenerateRequest) ([]Item, error)
}

type GenerateRequest struct {
	KnowledgeTags []string
	Count         int
	Source        string
	ActorUserID   string
	SpaceID       string
}
