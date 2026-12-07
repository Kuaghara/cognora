package approval

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/util"
)

type service struct {
	repository Repository
	now        func() time.Time
}

func NewService(repository Repository) (Service, error) {
	if repository == nil {
		return nil, errors.New("approval repository is required")
	}
	return &service{
		repository: repository,
		now:        func() time.Time { return time.Now().UTC() },
	}, nil
}

func (s *service) CreateFromPreview(
	ctx context.Context,
	actorUserID, spaceID, conversationID, runID string,
	sequenceNo int,
	pendingToolName string,
	previewJSON []byte,
	ttl time.Duration,
) (Grant, error) {
	if strings.TrimSpace(actorUserID) == "" ||
		strings.TrimSpace(spaceID) == "" ||
		strings.TrimSpace(conversationID) == "" ||
		strings.TrimSpace(runID) == "" ||
		sequenceNo < 1 ||
		ttl <= 0 {
		return Grant{}, ErrInvalidInput
	}
	executionTool, err := executionToolName(pendingToolName)
	if err != nil {
		return Grant{}, err
	}
	executionArgs, err := executionArguments(executionTool, previewJSON)
	if err != nil {
		return Grant{}, err
	}
	argsHash, err := HashArguments(executionArgs)
	if err != nil {
		return Grant{}, err
	}
	publicID, err := util.NewPublicID()
	if err != nil {
		return Grant{}, err
	}
	grant := Grant{
		PublicID:          publicID,
		ConversationID:    conversationID,
		RunID:             runID,
		Sequence:          sequenceNo,
		PendingToolName:   pendingToolName,
		ToolName:          executionTool,
		ExecutionArgsHash: argsHash,
		PreviewJSON:       append([]byte(nil), previewJSON...),
		ExpiresAt:         s.now().UTC().Add(ttl),
	}
	if err := s.repository.Create(ctx, actorUserID, spaceID, grant); err != nil {
		return Grant{}, err
	}
	return grant, nil
}

func (s *service) Consume(
	ctx context.Context,
	actorUserID, spaceID, runID string,
	sequenceNo int,
	toolName string,
	argumentsJSON []byte,
) error {
	if sequenceNo < 1 || strings.TrimSpace(toolName) == "" {
		return ErrInvalidInput
	}
	var arguments any
	if err := json.Unmarshal(argumentsJSON, &arguments); err != nil {
		return fmt.Errorf("%w: %v", ErrInvalidInput, err)
	}
	argsHash, err := HashArguments(arguments)
	if err != nil {
		return err
	}
	return s.repository.Consume(
		ctx,
		actorUserID,
		spaceID,
		runID,
		sequenceNo,
		toolName,
		argsHash,
		s.now().UTC(),
	)
}

func executionToolName(pending string) (string, error) {
	switch strings.TrimSpace(pending) {
	case "plan_generate":
		return "plan_create", nil
	case "plan_delete_preview":
		return "plan_delete_confirm", nil
	default:
		return "", ErrUnsupportedTool
	}
}

func executionArguments(toolName string, previewJSON []byte) (any, error) {
	var preview map[string]any
	if err := json.Unmarshal(previewJSON, &preview); err != nil {
		return nil, fmt.Errorf("%w: %v", ErrInvalidInput, err)
	}
	switch toolName {
	case "plan_create":
		draft, ok := preview["draft"]
		if !ok || draft == nil {
			return nil, ErrInvalidInput
		}
		return map[string]any{"draft": draft}, nil
	case "plan_delete_confirm":
		planID, ok := preview["planPublicId"].(string)
		if !ok || strings.TrimSpace(planID) == "" {
			return nil, ErrInvalidInput
		}
		return map[string]any{"planPublicId": planID}, nil
	default:
		return nil, ErrUnsupportedTool
	}
}

func HashArguments(value any) (string, error) {
	encoded, err := json.Marshal(value)
	if err != nil {
		return "", fmt.Errorf("%w: %v", ErrInvalidInput, err)
	}
	sum := sha256.Sum256(encoded)
	return hex.EncodeToString(sum[:]), nil
}
