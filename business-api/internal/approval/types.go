package approval

import (
	"context"
	"time"
)

type Grant struct {
	PublicID          string
	ConversationID    string
	RunID             string
	Sequence          int
	PendingToolName   string
	ToolName          string
	ExecutionArgsHash string
	PreviewJSON       []byte
	ExpiresAt         time.Time
}

type Repository interface {
	Create(ctx context.Context, actorUserID, spaceID string, grant Grant) error
	Consume(
		ctx context.Context,
		actorUserID, spaceID, runID string,
		sequenceNo int,
		toolName, argsHash string,
		now time.Time,
	) error
}

type Service interface {
	CreateFromPreview(
		ctx context.Context,
		actorUserID, spaceID, conversationID, runID string,
		sequenceNo int,
		pendingToolName string,
		previewJSON []byte,
		ttl time.Duration,
	) (Grant, error)
	Consume(
		ctx context.Context,
		actorUserID, spaceID, runID string,
		sequenceNo int,
		toolName string,
		argumentsJSON []byte,
	) error
}
