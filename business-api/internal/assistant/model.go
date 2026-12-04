// Package assistant 实现 AI 助学团会话管理、连接解耦 RunStream/RunManager 与单事务审批执行器。
package assistant

import (
	"context"
	"encoding/json"
	"time"
)

const (
	// MaxTitleRunes 限制会话标题最大字符数（对应 VARCHAR(255)）。
	MaxTitleRunes = 255
	// MaxMsgRunes 限制单条用户输入消息最大字符数。
	MaxMsgRunes = 16000
	// MaxClientIDRunes 限制幂等客户端消息标识长度（对应 VARCHAR(128)）。
	MaxClientIDRunes = 128
	// MaxMemTypeRunes 限制结构化记忆类型长度（对应 VARCHAR(64)）。
	MaxMemTypeRunes = 64
	// DefaultPageLimit 为会话与消息列表默认分页大小。
	DefaultPageLimit = 20
	// MaxPageLimit 为游标分页单页最大条数。
	MaxPageLimit = 100
	// DefaultRecentMsgs 为装配上下文时从库读取的最近消息窗口大小。
	DefaultRecentMsgs = 10
	// AutoTitleRunes 为首轮对话自动生成兜底标题截取长度。
	AutoTitleRunes = 20
	// DefaultConvTitle 为未命名新会话的默认标题。
	DefaultConvTitle = "新对话"
)

// AllowedReverseTools 声明助学团允许模型通过反向 gRPC 调用的 3 个只读 + 4 个低风险写工具。
// plan_create 与 plan_delete_confirm 严禁出现在此白名单中。
var AllowedReverseTools = []string{
	"plan_query",
	"wrongbook_query",
	"report_query",
	"plan_update",
	"target_date_update",
	"recite_article_create",
	"recommendation_generate",
}

// LifecycleStatus 表示会话生命周期状态。
type LifecycleStatus string

const (
	LifecycleActive  LifecycleStatus = "ACTIVE"
	LifecycleDeleted LifecycleStatus = "DELETED"
)

// RunStatus 表示助手 Run 持久化状态机枚举。
type RunStatus string

const (
	RunRunning         RunStatus = "RUNNING"
	RunWaitingInput    RunStatus = "WAITING_INPUT"
	RunWaitingApproval RunStatus = "WAITING_APPROVAL"
	RunInterrupted     RunStatus = "INTERRUPTED"
	RunRecovering      RunStatus = "RECOVERING"
	RunCompleted       RunStatus = "COMPLETED"
	RunCancelled       RunStatus = "CANCELLED"
	RunFailed          RunStatus = "FAILED"
	RunExpired         RunStatus = "EXPIRED"
)

// IsTerminal 判断 Run 状态是否已进入终态。
func (s RunStatus) IsTerminal() bool {
	return s == RunCompleted || s == RunCancelled || s == RunFailed || s == RunExpired
}

// WaitingKind 标识 Run 挂起等待的类型。
type WaitingKind string

const (
	WaitingInput    WaitingKind = "INPUT"
	WaitingApproval WaitingKind = "APPROVAL"
)

// PendingStatus 表示高风险待审批动作的状态机枚举。
type PendingStatus string

const (
	PendingWait      PendingStatus = "PENDING"
	PendingExecuting PendingStatus = "EXECUTING"
	PendingConsumed  PendingStatus = "CONSUMED"
	PendingRejected  PendingStatus = "REJECTED"
	PendingExpired   PendingStatus = "EXPIRED"
	PendingFailed    PendingStatus = "FAILED"
)

// ApprovalAction 表示用户对高风险审批提交的操作指令。
type ApprovalAction string

const (
	ActionApprove ApprovalAction = "APPROVE"
	ActionReject  ApprovalAction = "REJECT"
)

// Valid 校验审批操作枚举。
func (a ApprovalAction) Valid() bool {
	return a == ActionApprove || a == ActionReject
}

// StreamCfg 控制 RunStream 内存上限、合并窗口与超时配置（对齐 config/app.yaml）。
type StreamCfg struct {
	MergeInterval      time.Duration
	MaxBufferBytes     int
	MaxConcurrentRuns  int
	RetainedRunsMax    int
	RetainedTTL        time.Duration
	RunMaxDuration     time.Duration
	DBCommitTimeout    time.Duration
	WaitingInputTTL    time.Duration
	WaitingApprovalTTL time.Duration
}

// WithDefaults 补全未显式设置的默认值。
func (c StreamCfg) WithDefaults() StreamCfg {
	if c.MergeInterval <= 0 {
		c.MergeInterval = 40 * time.Millisecond
	}
	if c.MaxBufferBytes <= 0 {
		c.MaxBufferBytes = 256 * 1024
	}
	if c.MaxConcurrentRuns <= 0 {
		c.MaxConcurrentRuns = 50
	}
	if c.RetainedRunsMax <= 0 {
		c.RetainedRunsMax = 50
	}
	if c.RetainedTTL <= 0 {
		c.RetainedTTL = 60 * time.Second
	}
	if c.RunMaxDuration <= 0 {
		c.RunMaxDuration = 120 * time.Second
	}
	if c.DBCommitTimeout <= 0 {
		c.DBCommitTimeout = 5 * time.Second
	}
	if c.WaitingInputTTL <= 0 {
		c.WaitingInputTTL = 30 * time.Minute
	}
	if c.WaitingApprovalTTL <= 0 {
		c.WaitingApprovalTTL = 15 * time.Minute
	}
	return c
}

// Conversation 表示持久化助学对话会话实体。
type Conversation struct {
	ID                      string
	UserID                  uint64
	SpaceID                 uint64
	SpacePublicID           string
	Title                   string
	LifecycleStatus         LifecycleStatus
	State                   string
	ActiveRunID             *string
	LastRunID               *string
	LastMessageAt           *time.Time
	SummaryText             string
	LastSummarizedMessageID *string
	SummaryVersion          uint64
	SummaryUpdatedAt        *time.Time
	CreatedAt               time.Time
	UpdatedAt               time.Time
}

// PendingView 表示返回给客户端的待审批摘要视图。
type PendingView struct {
	RunID      string          `json:"runId"`
	SequenceNo uint32          `json:"sequenceNo"`
	ToolName   string          `json:"toolName"`
	Prompt     string          `json:"prompt"`
	Preview    json.RawMessage `json:"preview"`
	ExpiresAt  time.Time       `json:"expiresAt"`
	Actions    []string        `json:"actions"`
}

// ConversationDetail 聚合会话详情、派生状态与待审批/待输入提示。
type ConversationDetail struct {
	Conversation
	PendingApproval       *PendingView
	PendingInputPrompt    string
	PendingInputExpiresAt *time.Time
}

// Message 表示会话内的一条持久化消息。
type Message struct {
	ID             string
	ConversationID string
	UserID         uint64
	Role           string
	Content        string
	ContentJSON    json.RawMessage
	RunID          *string
	CreatedAt      time.Time
}

// Run 表示持久化助学执行实例与指标记录。
type Run struct {
	ID              string
	ConversationID  string
	UserID          uint64
	OriginRequestID string
	LastRequestID   *string
	ClientMessageID *string
	Status          RunStatus
	StateVersion    uint64
	CheckpointJSON  json.RawMessage
	WaitingKind     *WaitingKind
	WaitingSince    *time.Time
	WaitingDeadline *time.Time
	ResumeCount     uint32
	TerminalCode    string
	Model           string
	InputTokens     *uint64
	OutputTokens    *uint64
	CacheHitTokens  *uint64
	FirstTokenMs    *uint64
	TotalMs         *uint64
	ErrorCode       string
	CreatedAt       time.Time
	UpdatedAt       time.Time
	FinishedAt      *time.Time
}

// RunTurn 表示单个 Run 内的某一次执行回合（NEW_MESSAGE / RESUME_INPUT / APPROVAL_SUMMARY）。
type RunTurn struct {
	ID                 string
	RunID              string
	RequestID          string
	ClientMessageID    *string
	InputKind          string
	StateVersionBefore uint64
	StateVersionAfter  *uint64
	Status             string
	StartedAt          time.Time
	FinishedAt         *time.Time
}

// RunTransition 表示追加式 Run 状态迁移审计记录。
type RunTransition struct {
	ID         string
	RunID      string
	FromStatus string
	ToStatus   string
	EventType  string
	ActorType  string
	ActorID    string
	ReasonCode string
	CreatedAt  time.Time
}

// ToolInvocation 表示助学 Run 内的业务工具调用审计。
type ToolInvocation struct {
	ID            string
	RunID         string
	ToolName      string
	Status        string
	ArgumentsJSON json.RawMessage
	ArgsHash      string
	ResultJSON    json.RawMessage
	DurationMs    *uint64
	CreatedAt     time.Time
}

// PendingAction 表示统一高风险审批表 assistant_pending_actions 的记录。
type PendingAction struct {
	RunID         string
	SequenceNo    uint32
	UserID        uint64
	SpaceID       uint64
	ToolName      string
	ArgumentsJSON json.RawMessage
	PayloadHash   string
	PreviewJSON   json.RawMessage
	Status        PendingStatus
	CreatedAt     time.Time
	ExpiresAt     time.Time
	DecidedAt     *time.Time
}

// MemoryEntry 表示绑定用户与空间的结构化助教记忆条目。
type MemoryEntry struct {
	ID                   string
	UserID               uint64
	SpaceID              uint64
	SourceConversationID *string
	MemoryType           string
	ContentJSON          json.RawMessage
	UpdatedAt            time.Time
}

// StreamEvent 表示统一标准化 SSE 推流事件（不含 HTTP 依赖）。
type StreamEvent struct {
	Event     string          `json:"event"`
	RequestID string          `json:"requestId,omitempty"`
	RunID     string          `json:"runId,omitempty"`
	Seq       int64           `json:"seq"`
	Timestamp string          `json:"timestamp"`
	Stage     string          `json:"stage,omitempty"`
	Field     string          `json:"field,omitempty"`
	Delta     string          `json:"delta,omitempty"`
	ErrorCode string          `json:"errorCode,omitempty"`
	Message   string          `json:"message,omitempty"`
	Result    json.RawMessage `json:"result,omitempty"`
}

// StreamHandle 封装实时订阅或 MySQL 终态回放句柄，供上层按需消费 SSE 帧。
type StreamHandle struct {
	RunID          string
	ConversationID string
	RequestID      string
	ReplayOnly     bool
	consume        func(ctx context.Context, onEvent func(StreamEvent) error) error
}

// Stream 顺序消费事件流直到终态事件或调用方上下文取消（断连不会中止后台 Run）。
func (h *StreamHandle) Stream(ctx context.Context, onEvent func(StreamEvent) error) error {
	if h == nil || h.consume == nil {
		return nil
	}
	return h.consume(ctx, onEvent)
}

// CreateConvInput 为创建新会话的入参。
type CreateConvInput struct {
	SpacePublicID string
	Title         string
}

// ListConvFilter 为会话列表游标分页入参。
type ListConvFilter struct {
	SpacePublicID string
	Cursor        string
	Limit         int
}

// ListMsgFilter 为历史消息倒序游标分页入参。
type ListMsgFilter struct {
	Before string
	Limit  int
}

// SendMsgInput 为发送消息或自动回复 WAITING_INPUT 的入参。
type SendMsgInput struct {
	Content              string
	ClientMessageID      string
	RequestID            string
	ExpectedStateVersion *uint64
}

// ResumeInputReq 为显式恢复 WAITING_INPUT Run 的入参。
type ResumeInputReq struct {
	Content              string
	ClientMessageID      string
	RequestID            string
	ExpectedStateVersion *uint64
}

// ApproveInput 为提交高风险审批决定（APPROVE/REJECT）的入参。
type ApproveInput struct {
	Decision   ApprovalAction
	SequenceNo uint32
	Content    string
	RequestID  string
}

// SaveMemoryInput 为写入或更新空间助教结构化记忆的入参。
type SaveMemoryInput struct {
	ID                   string
	SourceConversationID *string
	MemoryType           string
	ContentJSON          json.RawMessage
}
