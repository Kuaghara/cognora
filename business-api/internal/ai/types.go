// Package ai 封装调用无状态 ai-service 的单一 gRPC 连接、拦截器、流防泄漏与错误映射。
package ai

import "context"

// TurnMode 指定 ExecuteTurn 的无状态执行模式。
type TurnMode string

const (
	// TurnNewMessage 表示新用户消息（按意图注入业务工具）。
	TurnNewMessage TurnMode = "NEW_MESSAGE"
	// TurnResumeInput 表示回复 WAITING_INPUT 追问（继续携带业务工具）。
	TurnResumeInput TurnMode = "RESUME_INPUT"
	// TurnApprovalSummary 表示 Go 单事务审批完成后生成纯自然语言总结（禁写/审批工具）。
	TurnApprovalSummary TurnMode = "APPROVAL_SUMMARY"
)

// Valid 校验执行模式枚举是否合法。
func (m TurnMode) Valid() bool {
	return m == TurnNewMessage || m == TurnResumeInput || m == TurnApprovalSummary
}

// ApprovalDecision 表示 Go 本地提交后的审批结论。
type ApprovalDecision string

const (
	// DecisionApproved 表示用户同意并已由 Go 单事务落库。
	DecisionApproved ApprovalDecision = "APPROVED"
	// DecisionRejected 表示用户拒绝待审批动作。
	DecisionRejected ApprovalDecision = "REJECTED"
)

// Valid 校验审批结论是否合法。
func (d ApprovalDecision) Valid() bool {
	return d == DecisionApproved || d == DecisionRejected
}

// CallAuth 携带需写入内部委托 JWT 的用户、空间、会话与允许工具集。
type CallAuth struct {
	UserID         string
	SpaceID        string
	ConversationID string
	RunID          string
	Scope          string
	AllowedTools   []string
}

// SpaceContext 传递当前学习空间与助教人设给无状态 ai-service。
type SpaceContext struct {
	PublicID      string
	TemplateType  string
	DisplayName   string
	AssistantName string
	AssistantBio  string
	TargetDate    string
	Goal          string
}

// ChatMessage 表示无状态会话或快捷阅读追问的一条历史消息。
type ChatMessage struct {
	Role    string
	Content string
}

// ApprovalOutcome 在 APPROVAL_SUMMARY 模式下传递 Go 单事务提交结果。
type ApprovalOutcome struct {
	SequenceNo  int32
	ToolName    string
	Decision    ApprovalDecision
	ResultJSON  string
	PreviewJSON string
}

// ExecuteTurnReq 表示统一助学流式执行入参。
type ExecuteTurnReq struct {
	RequestID          string
	ConversationID     string
	RunID              string
	TurnMode           TurnMode
	Space              SpaceContext
	Summary            string
	RecentMessages     []ChatMessage
	UserInput          string
	PendingInputPrompt string
	ApprovalOutcome    *ApprovalOutcome
}

// HarnessEvent 是与 protobuf 隔离的助学/周报/阅读流事件。
type HarnessEvent struct {
	Event          string
	RequestID      string
	RunID          string
	Stage          string
	Field          string
	Delta          string
	Seq            int64
	ErrorCode      string
	ErrorMessage   string
	ResultJSON     string
	ResourceID     string
	StateVersion   int64
	InputTokens    int64
	OutputTokens   int64
	CacheHitTokens int64
}

// FeatureEvent 是与 protobuf 隔离的拍照/背诵推理流事件。
type FeatureEvent struct {
	Event        string
	RequestID    string
	Seq          int64
	Stage        string
	Field        string
	Delta        string
	ResultJSON   string
	ErrorCode    string
	ErrorMessage string
}

// QuickReaderReq 表示彻底无状态的阅读器快捷 AI 入参。
type QuickReaderReq struct {
	RequestID       string
	MaterialID      string
	MaterialTitle   string
	SelectedText    string
	ContextBefore   string
	ContextAfter    string
	Action          string
	Question        string
	HistoryMessages []ChatMessage
}

// RecommendReq 表示推荐题生成请求。
type RecommendReq struct {
	RequestID     string
	KnowledgeTags []string
	Count         int32
	Source        string
}

// RecommendItem 表示单道推荐题草稿。
type RecommendItem struct {
	Question      string
	AnswerText    string
	KnowledgeTags []string
	Reason        string
	Priority      int32
}

// RecommendResp 表示推荐生成结果。
type RecommendResp struct {
	RequestID string
	Items     []RecommendItem
	Source    string
	Model     string
}

// CorrectTextReq 表示错题 OCR 题干纠错请求。
type CorrectTextReq struct {
	RequestID      string
	RawText        string
	SourceRecordID string
	TextKind       string
}

// TextCorrection 表示单条纠错修订项。
type TextCorrection struct {
	From string
	To   string
	Type string
}

// CorrectTextResp 表示文本纠错响应。
type CorrectTextResp struct {
	RawText           string
	CorrectedText     string
	Corrections       []TextCorrection
	Confidence        float64
	Source            string
	NeedsConfirmation bool
}

// OCRReq 表示单张图片 OCR 请求。
type OCRReq struct {
	RequestID  string
	ImageBytes []byte
	MimeType   string
}

// OCRResp 表示图片 OCR 识别结果。
type OCRResp struct {
	RequestID     string
	Engine        string
	Model         string
	Text          string
	Confidence    float64
	MinConfidence float64
	InferenceMs   float64
}

// ASRReq 表示单次音频转写请求。
type ASRReq struct {
	RequestID    string
	AudioBytes   []byte
	MimeType     string
	Language     string
	SampleRateHz *int32
	Channels     *int32
}

// ASRResp 表示单次音频转写响应。
type ASRResp struct {
	RequestID   string
	Engine      string
	Language    string
	Text        string
	InferenceMs float64
}

// ASRStart 表示双向流式 ASR 首包元数据。
type ASRStart struct {
	RequestID    string
	MimeType     string
	Language     string
	SampleRateHz *int32
	Channels     *int32
}

// ASRChunk 表示流式 ASR 返回的分片文本。
type ASRChunk struct {
	Sequence   int64
	Text       string
	Confidence *float64
	StartMs    int64
	EndMs      int64
	IsFinal    bool
}

// PhotoSolveReq 表示第一步拍照解题请求。
type PhotoSolveReq struct {
	RequestID       string
	ProblemRecordID string
	ImageBytes      []byte
	MimeType        string
	ClientOCRText   string
	JudgeSessionID  string
}

// PhotoJudgeReq 表示第二步拍照判题请求（参考解由 Go 从 Redis 读出后显式传入）。
type PhotoJudgeReq struct {
	RequestID              string
	ProblemRecordID        string
	JudgeSessionID         string
	ImageBytes             []byte
	MimeType               string
	ClientOCRText          string
	QuestionText           string
	ReferenceAnswer        string
	ReferenceAnalysis      string
	ReferenceKnowledgeTags []string
}

// ReciteReviewReq 表示 85 <= accuracy < 95 时的背诵语义复核请求。
type ReciteReviewReq struct {
	RequestID          string
	ReciteRecordID     string
	TargetText         string
	ASRText            string
	ASRConfidence      float64
	DeterministicScore float64
	ComparisonJSON     string
}

// ASRStreamClient 定义双向音频流客户端的最小操作集合。
type ASRStreamClient interface {
	SendStart(start ASRStart) error
	SendChunk(reqID string, chunk []byte) error
	Finish(reqID string) error
	Recv() (ASRChunk, error)
	Close() error
}

// Service 抽象 ai-service 全部 RPC 能力，供业务层按需依赖与 aifake 替换。
type Service interface {
	CheckHealth(ctx context.Context) error
	ExecuteTurn(ctx context.Context, req ExecuteTurnReq, onEvent func(HarnessEvent) error) error
	InterpretReport(ctx context.Context, reqID, reportJSON string, onEvent func(HarnessEvent) error) error
	GenerateRecommendations(ctx context.Context, req RecommendReq) (RecommendResp, error)
	QuickReaderChat(ctx context.Context, req QuickReaderReq, onEvent func(HarnessEvent) error) error
	CorrectText(ctx context.Context, req CorrectTextReq) (CorrectTextResp, error)
	RecognizeOCR(ctx context.Context, req OCRReq) (OCRResp, error)
	TranscribeASR(ctx context.Context, req ASRReq) (ASRResp, error)
	OpenASRStream(ctx context.Context) (ASRStreamClient, error)
	PhotoSolve(ctx context.Context, req PhotoSolveReq, onEvent func(FeatureEvent) error) error
	PhotoJudge(ctx context.Context, req PhotoJudgeReq, onEvent func(FeatureEvent) error) error
	ReciteReview(ctx context.Context, req ReciteReviewReq, onEvent func(FeatureEvent) error) error
	Close() error
}
