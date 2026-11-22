package ai

import (
	"context"
	"errors"
	"fmt"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

var ErrQuickReaderSessionExpired = errors.New("quick reader session is absent or expired")

// ResolveTurn asks ai-service to classify the next action for one conversation.
func (c *Client) ResolveTurn(
	ctx context.Context,
	request ResolveTurnRequest,
) (*zhijianv1.ResolveTurnResponse, error) {
	if request.Lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, request.Lease, "assistant:resolve-turn", request.RequestID)
	if err != nil {
		return nil, err
	}
	response, err := c.assistant.ResolveTurn(ctx, &zhijianv1.ResolveTurnRequest{
		RequestId:       requestIDOrContext(ctx, request.RequestID),
		ConversationId:  request.ConversationID,
		ClientMessageId: request.ClientMessageID,
		ProposedRunId:   request.ProposedRunID,
		InputKind:       request.InputKind,
		RunId:           request.RunID,
		SequenceNo:      request.SequenceNo,
		Lease:           request.Lease,
		Decision:        request.Decision,
	})
	if err != nil {
		return nil, fmt.Errorf("resolve assistant turn: %w", err)
	}
	return response, nil
}

// ResolveTurnRequest is the wire input for AssistantHarnessService.ResolveTurn.
type ResolveTurnRequest struct {
	RequestID       string
	ConversationID  string
	ClientMessageID string
	ProposedRunID   string
	InputKind       zhijianv1.InputKind
	RunID           string
	SequenceNo      int32
	Decision        zhijianv1.ResumeDecision
	Lease           *zhijianv1.RunLease
}

// HarnessEventStream receives one server-streaming Assistant response.
type HarnessEventStream interface {
	Recv() (*zhijianv1.HarnessEvent, error)
}

// CreateConversation creates one Assistant conversation in ai_db.
func (c *Client) CreateConversation(
	ctx context.Context,
	requestID string,
	title string,
	lease *zhijianv1.RunLease,
) (*zhijianv1.Conversation, error) {
	if lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, lease, "assistant:conversation:create", requestID)
	if err != nil {
		return nil, err
	}
	response, err := c.assistant.CreateConversation(ctx, &zhijianv1.CreateConversationRequest{
		RequestId: requestIDOrContext(ctx, requestID),
		SpaceId:   lease.SpaceId,
		Title:     title,
		Lease:     lease,
	})
	if err != nil {
		return nil, fmt.Errorf("create assistant conversation: %w", err)
	}
	return response, nil
}

// ListConversations returns a cursor page of conversations.
func (c *Client) ListConversations(
	ctx context.Context,
	requestID string,
	spaceID string,
	cursor string,
	limit int32,
	lease *zhijianv1.RunLease,
) (*zhijianv1.ConversationPage, error) {
	if lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, lease, "assistant:conversation:list", requestID)
	if err != nil {
		return nil, err
	}
	response, err := c.assistant.ListConversations(ctx, &zhijianv1.ListConversationsRequest{
		RequestId: requestIDOrContext(ctx, requestID),
		SpaceId:   spaceID,
		Cursor:    cursor,
		Limit:     limit,
		Lease:     lease,
	})
	if err != nil {
		return nil, fmt.Errorf("list assistant conversations: %w", err)
	}
	return response, nil
}

// GetConversation returns one conversation.
func (c *Client) GetConversation(
	ctx context.Context,
	requestID string,
	conversationID string,
	lease *zhijianv1.RunLease,
) (*zhijianv1.Conversation, error) {
	if lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, lease, "assistant:conversation:get", requestID)
	if err != nil {
		return nil, err
	}
	response, err := c.assistant.GetConversation(ctx, &zhijianv1.GetConversationRequest{
		RequestId:      requestIDOrContext(ctx, requestID),
		ConversationId: conversationID,
		Lease:          lease,
	})
	if err != nil {
		return nil, fmt.Errorf("get assistant conversation: %w", err)
	}
	return response, nil
}

// GetMessages returns a cursor page of messages.
func (c *Client) GetMessages(
	ctx context.Context,
	requestID string,
	conversationID string,
	before string,
	limit int32,
	lease *zhijianv1.RunLease,
) (*zhijianv1.ConversationMessagePage, error) {
	if lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, lease, "assistant:messages:get", requestID)
	if err != nil {
		return nil, err
	}
	response, err := c.assistant.GetMessages(ctx, &zhijianv1.GetMessagesRequest{
		RequestId:      requestIDOrContext(ctx, requestID),
		ConversationId: conversationID,
		Before:         before,
		Limit:          limit,
		Lease:          lease,
	})
	if err != nil {
		return nil, fmt.Errorf("get assistant messages: %w", err)
	}
	return response, nil
}

// RenameConversation changes a conversation title.
func (c *Client) RenameConversation(
	ctx context.Context,
	requestID string,
	conversationID string,
	title string,
	lease *zhijianv1.RunLease,
) (*zhijianv1.Conversation, error) {
	if lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, lease, "assistant:conversation:rename", requestID)
	if err != nil {
		return nil, err
	}
	response, err := c.assistant.RenameConversation(ctx, &zhijianv1.RenameConversationRequest{
		RequestId:      requestIDOrContext(ctx, requestID),
		ConversationId: conversationID,
		Title:          title,
		Lease:          lease,
	})
	if err != nil {
		return nil, fmt.Errorf("rename assistant conversation: %w", err)
	}
	return response, nil
}

// DeleteConversation soft-deletes a conversation.
func (c *Client) DeleteConversation(
	ctx context.Context,
	requestID string,
	conversationID string,
	lease *zhijianv1.RunLease,
) (bool, error) {
	if lease == nil {
		return false, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, lease, "assistant:conversation:delete", requestID)
	if err != nil {
		return false, err
	}
	response, err := c.assistant.DeleteConversation(ctx, &zhijianv1.DeleteConversationRequest{
		RequestId:      requestIDOrContext(ctx, requestID),
		ConversationId: conversationID,
		Lease:          lease,
	})
	if err != nil {
		return false, fmt.Errorf("delete assistant conversation: %w", err)
	}
	return response.GetDeleted(), nil
}

// ChatRequest is the internal request for one Assistant model run.
type ChatRequest struct {
	RequestID            string
	ConversationID       string
	ClientMessageID      string
	Content              string
	ExpectedStateVersion int64
	SpaceContext         *zhijianv1.SpaceContext
	Lease                *zhijianv1.RunLease
}

// Chat starts a server-streaming Harness run.
func (c *Client) Chat(ctx context.Context, request ChatRequest) (HarnessEventStream, error) {
	if request.Lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, request.Lease, "assistant:chat", request.RequestID)
	if err != nil {
		return nil, err
	}
	stream, err := c.assistant.Chat(ctx, &zhijianv1.ChatRequest{
		RequestId:            requestIDOrContext(ctx, request.RequestID),
		ConversationId:       request.ConversationID,
		ClientMessageId:      request.ClientMessageID,
		Content:              request.Content,
		ExpectedStateVersion: request.ExpectedStateVersion,
		SpaceContext:         request.SpaceContext,
		Lease:                request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("start assistant chat: %w", err)
	}
	return stream, nil
}

// ResumeRunRequest continues a waiting Assistant run.
type ResumeRunRequest struct {
	RequestID            string
	ConversationID       string
	RunID                string
	Content              string
	Decision             zhijianv1.ResumeDecision
	SequenceNo           int32
	ExpectedStateVersion int64
	Lease                *zhijianv1.RunLease
}

// ResumeRun starts a server-streaming resumed Harness run.
func (c *Client) ResumeRun(
	ctx context.Context,
	request ResumeRunRequest,
) (HarnessEventStream, error) {
	if request.Lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, request.Lease, "assistant:resume", request.RequestID)
	if err != nil {
		return nil, err
	}
	stream, err := c.assistant.ResumeRun(ctx, &zhijianv1.ResumeRunRequest{
		RequestId:            requestIDOrContext(ctx, request.RequestID),
		ConversationId:       request.ConversationID,
		RunId:                request.RunID,
		Content:              request.Content,
		Decision:             request.Decision,
		SequenceNo:           request.SequenceNo,
		ExpectedStateVersion: request.ExpectedStateVersion,
		Lease:                request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("resume assistant run: %w", err)
	}
	return stream, nil
}

// InterpretReportRequest asks the Harness for a report interpretation stream.
type InterpretReportRequest struct {
	RequestID  string
	ReportJSON string
	Lease      *zhijianv1.RunLease
}

// InterpretReport starts the report-interpretation server stream.
func (c *Client) InterpretReport(
	ctx context.Context,
	request InterpretReportRequest,
) (HarnessEventStream, error) {
	if request.Lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, request.Lease, "report:interpret", request.RequestID)
	if err != nil {
		return nil, err
	}
	stream, err := c.assistant.InterpretReport(ctx, &zhijianv1.InterpretReportRequest{
		RequestId:  requestIDOrContext(ctx, request.RequestID),
		ReportJson: request.ReportJSON,
		Lease:      request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("interpret weekly report: %w", err)
	}
	return stream, nil
}

// GenerateRecommendationsRequest asks ai-service for structured practice items.
type GenerateRecommendationsRequest struct {
	RequestID     string
	KnowledgeTags []string
	Count         int32
	Source        string
	Lease         *zhijianv1.RunLease
}

// GenerateRecommendations performs one structured model call.
func (c *Client) GenerateRecommendations(
	ctx context.Context,
	request GenerateRecommendationsRequest,
) (*zhijianv1.GenerateRecommendationsResponse, error) {
	if request.Lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(
		ctx,
		request.Lease,
		"recommendation:generate",
		request.RequestID,
	)
	if err != nil {
		return nil, err
	}
	response, err := c.assistant.GenerateRecommendations(
		ctx,
		&zhijianv1.GenerateRecommendationsRequest{
			RequestId:     requestIDOrContext(ctx, request.RequestID),
			KnowledgeTags: append([]string(nil), request.KnowledgeTags...),
			Count:         request.Count,
			Source:        request.Source,
			Lease:         request.Lease,
		},
	)
	if err != nil {
		return nil, fmt.Errorf("generate recommendations: %w", err)
	}
	return response, nil
}

// QuickReaderChatRequest continues a TTL-bound reader conversation.
type QuickReaderChatRequest struct {
	RequestID      string
	QuickSessionID string
	MaterialID     string
	MaterialTitle  string
	SelectedText   string
	ContextBefore  string
	ContextAfter   string
	Question       string
	Action         string
	Lease          *zhijianv1.RunLease
}

// QuickReaderChat starts a server-streaming reader conversation.
func (c *Client) QuickReaderChat(
	ctx context.Context,
	request QuickReaderChatRequest,
) (HarnessEventStream, error) {
	if request.Lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(ctx, request.Lease, "reader:quick-chat", request.RequestID)
	if err != nil {
		return nil, err
	}
	stream, err := c.assistant.QuickReaderChat(ctx, &zhijianv1.QuickReaderChatRequest{
		RequestId:      requestIDOrContext(ctx, request.RequestID),
		QuickSessionId: request.QuickSessionID,
		MaterialId:     request.MaterialID,
		MaterialTitle:  request.MaterialTitle,
		SelectedText:   request.SelectedText,
		ContextBefore:  request.ContextBefore,
		ContextAfter:   request.ContextAfter,
		Question:       request.Question,
		Action:         request.Action,
		Lease:          request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("start quick reader chat: %w", err)
	}
	return stream, nil
}

// SaveQuickReaderConversation persists a TTL-bound reader session as a normal conversation.
type SaveQuickReaderConversationRequest struct {
	RequestID      string
	QuickSessionID string
	MaterialID     string
	SpaceID        string
	Title          string
	Lease          *zhijianv1.RunLease
}

func (c *Client) SaveQuickReaderConversation(
	ctx context.Context,
	request SaveQuickReaderConversationRequest,
) (*zhijianv1.Conversation, error) {
	if request.Lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(
		ctx,
		request.Lease,
		"reader:save-conversation",
		request.RequestID,
	)
	if err != nil {
		return nil, err
	}
	response, err := c.assistant.SaveQuickReaderConversation(
		ctx,
		&zhijianv1.SaveQuickReaderConversationRequest{
			RequestId:      requestIDOrContext(ctx, request.RequestID),
			QuickSessionId: request.QuickSessionID,
			MaterialId:     request.MaterialID,
			SpaceId:        request.SpaceID,
			Title:          request.Title,
			Lease:          request.Lease,
		},
	)
	if err != nil {
		if status.Code(err) == codes.NotFound {
			return nil, fmt.Errorf("%w: %v", ErrQuickReaderSessionExpired, err)
		}
		return nil, fmt.Errorf("save quick reader conversation: %w", err)
	}
	return response, nil
}

// CorrectTextRequest asks the Harness for a safe OCR text correction.
type CorrectTextRequest struct {
	RequestID      string
	RawText        string
	SourceRecordID string
	TextKind       zhijianv1.TextKind
	Lease          *zhijianv1.RunLease
}

func (c *Client) CorrectText(
	ctx context.Context,
	request CorrectTextRequest,
) (*zhijianv1.CorrectTextResponse, error) {
	if request.Lease == nil {
		return nil, errors.New("run lease is required")
	}
	ctx, err := c.withInternalAuth(
		ctx,
		request.Lease,
		"assistant:correct-text",
		request.RequestID,
	)
	if err != nil {
		return nil, err
	}
	response, err := c.assistant.CorrectText(ctx, &zhijianv1.CorrectTextRequest{
		RequestId:      requestIDOrContext(ctx, request.RequestID),
		RawText:        request.RawText,
		SourceRecordId: request.SourceRecordID,
		TextKind:       request.TextKind,
		Lease:          request.Lease,
	})
	if err != nil {
		return nil, fmt.Errorf("correct text: %w", err)
	}
	return response, nil
}
