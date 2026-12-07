package assistant

import (
	"context"
	"encoding/json"
	"time"
)

// SpaceInfo 汇总空间归属与助教人设，供会话校验与无状态 AI 上下文装配。
type SpaceInfo struct {
	UserID        uint64
	SpaceID       uint64
	UserPublicID  string
	SpacePublicID string
	Name          string
	TemplateType  string
	Goal          string
	TargetDate    string
	AssistantName string
	AssistantBio  string
}

// SpaceContextLoader 解析用户归属空间与助教人设（由 composition 适配 internal/space）。
type SpaceContextLoader interface {
	LoadSpace(ctx context.Context, actorPublicID, spacePublicID string) (SpaceInfo, error)
}

// ApprovedPlanTask 描述审批生成计划的单条任务草案。
type ApprovedPlanTask struct {
	Title           string
	Date            time.Time
	StartTime       string
	EndTime         string
	DurationMinutes *int
	Type            string
	Note            string
}

// ApprovedPlanInput 为审批通过后在单事务内创建学习计划的入参。
type ApprovedPlanInput struct {
	Title       string
	Description string
	PlanType    string
	StartDate   time.Time
	EndDate     time.Time
	Tasks       []ApprovedPlanTask
}

// ApprovedPlanResult 为单事务创建学习计划后的回执摘要。
type ApprovedPlanResult struct {
	PlanPublicID string `json:"planPublicId"`
	Title        string `json:"title"`
	StartDate    string `json:"startDate"`
	EndDate      string `json:"endDate"`
	TaskCount    int    `json:"taskCount"`
}

// PlanDeleteInfo 为 plan_delete_preview 返回的影响摘要。
type PlanDeleteInfo struct {
	PlanPublicID string `json:"planPublicId"`
	Title        string `json:"title"`
	StartDate    string `json:"startDate"`
	EndDate      string `json:"endDate"`
	TaskCount    int    `json:"taskCount"`
}

// PlanApprover 抽象审批通过后在当前 DB.InTx 上下文内执行的计划落库动作。
type PlanApprover interface {
	CreateApprovedPlan(ctx context.Context, actorPublicID string, in ApprovedPlanInput) (ApprovedPlanResult, error)
	DeleteApprovedPlan(ctx context.Context, actorPublicID, planPublicID string) error
	PreviewDeletePlan(ctx context.Context, actorPublicID, planPublicID string) (PlanDeleteInfo, error)
}

// CursorKey 保存游标分页的时间戳与 ID 锚点，供存储实现与 assistantfake 复用。
type CursorKey struct {
	At time.Time
	ID string
}

// Repository 定义助学团 8 张 MySQL 表的持久化契约（所有写方法自动加入 ctx 内的 DB.InTx）。
type Repository interface {
	CreateConv(ctx context.Context, conv Conversation) error
	GetConv(ctx context.Context, userID, spaceID uint64, convID string) (Conversation, error)
	LockConvForUpdate(ctx context.Context, userID, spaceID uint64, convID string) (Conversation, error)
	ListConvs(ctx context.Context, userID, spaceID uint64, cur *CursorKey, limit int) ([]Conversation, error)
	RenameConv(ctx context.Context, userID, spaceID uint64, convID, title string, at time.Time) error
	UpdateConvRun(
		ctx context.Context,
		convID string,
		activeRunID *string,
		lastRunID *string,
		lastMsgAt *time.Time,
		title *string,
		at time.Time,
	) error
	ClearActiveRun(ctx context.Context, convID, runID string, lastMsgAt *time.Time, title *string, at time.Time) error
	HardDeleteConv(ctx context.Context, userID, spaceID uint64, convID string) error

	InsertMessage(ctx context.Context, msg Message) error
	ListMessages(ctx context.Context, userID uint64, convID string, before *CursorKey, limit int) ([]Message, error)
	ListRecentMsgs(ctx context.Context, userID uint64, convID string, limit int) ([]Message, error)
	FindRunReply(ctx context.Context, userID uint64, runID string) (Message, error)

	CreateRun(ctx context.Context, run Run) error
	GetRun(ctx context.Context, userID uint64, runID string) (Run, error)
	LockRunForUpdate(ctx context.Context, userID uint64, runID string) (Run, error)
	FindByClientMsg(ctx context.Context, convID, clientMsgID string) (Run, error)
	FindByOriginReq(ctx context.Context, originReqID string) (Run, error)
	UpdateRun(ctx context.Context, run Run) error
	MarkRunningInterrupted(ctx context.Context, at time.Time) (int64, error)

	InsertRunTurn(ctx context.Context, turn RunTurn) error
	FinishRunTurn(ctx context.Context, turnID, status string, stateAfter *uint64, at time.Time) error
	InsertTransition(ctx context.Context, tr RunTransition) error
	InsertToolBatch(ctx context.Context, items []ToolInvocation) error

	InsertPending(ctx context.Context, item PendingAction) error
	LockPendingAction(ctx context.Context, runID string, seqNo uint32) (PendingAction, error)
	GetLatestPending(ctx context.Context, runID string) (PendingAction, error)
	NextPendingSeq(ctx context.Context, runID string) (uint32, error)
	UpdatePendingStatus(ctx context.Context, runID string, seqNo uint32, status PendingStatus, at time.Time) error
	ExpireRunPending(ctx context.Context, runID string, at time.Time) error

	ListMemories(ctx context.Context, userID, spaceID uint64, memType string, limit int) ([]MemoryEntry, error)
	UpsertMemory(ctx context.Context, item MemoryEntry) error
}

// canonicalJSON 将任意对象规范化为键有序、无多余空白且不转义 HTML 的 JSON 字节。
func canonicalJSON(raw json.RawMessage) (json.RawMessage, error) {
	var parsed any
	if err := json.Unmarshal(raw, &parsed); err != nil {
		return nil, err
	}
	return marshalCanonical(parsed)
}
