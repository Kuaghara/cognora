package httptransport

import (
	"encoding/json"

	"github.com/Kuaghara/cognora/business-api/internal/assistant"
)

type createConvReq struct {
	SpaceID string `json:"spaceId"`
	Title   string `json:"title"`
}

type renameConvReq struct {
	Title string `json:"title"`
}

type sendMsgReq struct {
	Content              string  `json:"content"`
	ClientMessageID      string  `json:"clientMessageId"`
	ExpectedStateVersion *uint64 `json:"expectedStateVersion"`
}

type resumeRunReq struct {
	ConversationID       string  `json:"conversationId"`
	Content              string  `json:"content"`
	ClientMessageID      string  `json:"clientMessageId"`
	ExpectedStateVersion *uint64 `json:"expectedStateVersion"`
}

type approvalReq struct {
	ConversationID string `json:"conversationId"`
	Decision       string `json:"decision"`
	SequenceNo     uint32 `json:"sequenceNo"`
	Content        string `json:"content"`
}

type saveMemoryReq struct {
	ID                   string          `json:"id"`
	SourceConversationID *string         `json:"sourceConversationId"`
	MemoryType           string          `json:"memoryType"`
	Content              json.RawMessage `json:"content"`
}

type pendingApprovalDTO struct {
	RunID      string          `json:"runId"`
	SequenceNo uint32          `json:"sequenceNo"`
	ToolName   string          `json:"toolName"`
	Prompt     string          `json:"prompt"`
	Preview    json.RawMessage `json:"preview"`
	ExpiresAt  string          `json:"expiresAt"`
	Actions    []string        `json:"actions"`
}

type convDTO struct {
	ID                    string              `json:"id"`
	SpaceID               string              `json:"spaceId"`
	Title                 string              `json:"title"`
	State                 string              `json:"state"`
	ActiveRunID           *string             `json:"activeRunId"`
	LastRunID             string              `json:"lastRunId"`
	LastMessageAt         string              `json:"lastMessageAt"`
	CreatedAt             string              `json:"createdAt"`
	UpdatedAt             string              `json:"updatedAt"`
	PendingApproval       *pendingApprovalDTO `json:"pendingApproval,omitempty"`
	PendingInputPrompt    string              `json:"pendingInputPrompt"`
	PendingInputExpiresAt string              `json:"pendingInputExpiresAt"`
}

type convPageDTO struct {
	Items      []convDTO `json:"items"`
	NextCursor string    `json:"nextCursor"`
	HasNext    bool      `json:"hasNext"`
}

type msgDTO struct {
	ID             string          `json:"id"`
	ConversationID string          `json:"conversationId"`
	Role           string          `json:"role"`
	Content        string          `json:"content"`
	ContentJSON    json.RawMessage `json:"contentJson,omitempty"`
	RunID          string          `json:"runId"`
	CreatedAt      string          `json:"createdAt"`
}

type msgPageDTO struct {
	Items      []msgDTO `json:"items"`
	NextCursor string   `json:"nextCursor"`
	HasNext    bool     `json:"hasNext"`
}

type cancelRunDTO struct {
	RunID          string `json:"runId"`
	ConversationID string `json:"conversationId"`
	Status         string `json:"status"`
	FinishedAt     string `json:"finishedAt"`
}

type memoryDTO struct {
	ID                   string          `json:"id"`
	SourceConversationID *string         `json:"sourceConversationId,omitempty"`
	MemoryType           string          `json:"memoryType"`
	Content              json.RawMessage `json:"content"`
	UpdatedAt            string          `json:"updatedAt"`
}

func toConvDTO(c assistant.Conversation) convDTO {
	dto := convDTO{
		ID:          c.ID,
		SpaceID:     c.SpacePublicID,
		Title:       c.Title,
		State:       c.State,
		ActiveRunID: c.ActiveRunID,
		CreatedAt:   fmtTime(c.CreatedAt),
		UpdatedAt:   fmtTime(c.UpdatedAt),
	}
	if c.LastRunID != nil {
		dto.LastRunID = *c.LastRunID
	}
	if c.LastMessageAt != nil {
		dto.LastMessageAt = fmtTime(*c.LastMessageAt)
	}
	return dto
}

func toConvDetailDTO(d assistant.ConversationDetail) convDTO {
	dto := toConvDTO(d.Conversation)
	dto.PendingInputPrompt = d.PendingInputPrompt
	if d.PendingInputExpiresAt != nil {
		dto.PendingInputExpiresAt = fmtTime(*d.PendingInputExpiresAt)
	}
	if d.PendingApproval != nil {
		dto.PendingApproval = &pendingApprovalDTO{
			RunID:      d.PendingApproval.RunID,
			SequenceNo: d.PendingApproval.SequenceNo,
			ToolName:   d.PendingApproval.ToolName,
			Prompt:     d.PendingApproval.Prompt,
			Preview:    d.PendingApproval.Preview,
			ExpiresAt:  fmtTime(d.PendingApproval.ExpiresAt),
			Actions:    nonNilStrs(d.PendingApproval.Actions),
		}
	}
	return dto
}

func toMsgDTO(m assistant.Message) msgDTO {
	dto := msgDTO{
		ID:             m.ID,
		ConversationID: m.ConversationID,
		Role:           m.Role,
		Content:        m.Content,
		ContentJSON:    m.ContentJSON,
		CreatedAt:      fmtTime(m.CreatedAt),
	}
	if m.RunID != nil {
		dto.RunID = *m.RunID
	}
	return dto
}

func toMemoryDTO(m assistant.MemoryEntry) memoryDTO {
	return memoryDTO{
		ID:                   m.ID,
		SourceConversationID: m.SourceConversationID,
		MemoryType:           m.MemoryType,
		Content:              m.ContentJSON,
		UpdatedAt:            fmtTime(m.UpdatedAt),
	}
}

func derefStr(ptr *string) string {
	if ptr == nil {
		return ""
	}
	return *ptr
}
