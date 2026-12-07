// Package photo 实现拍照解题（SOLVE）与可选手写解答判题（JUDGE）领域逻辑。
// 原始图片字节仅在内存中流转推理，绝不落盘、不入库、不写 Redis；
// 临时参考解仅存入 Go Redis（30m TTL）并在第二步判题完成后立即删除。
package photo

import (
	"strings"
	"time"
)

// Mode 表示题记录的生命周期模式。
type Mode string

const (
	// ModeSolve 表示单步拍照解题记录（is_correct 与 score 为空）。
	ModeSolve Mode = "SOLVE"
	// ModeJudge 表示已完成第二步手写解答判题的记录。
	ModeJudge Mode = "JUDGE"
)

// Valid 校验题记录模式是否合法。
func (m Mode) Valid() bool {
	return m == ModeSolve || m == ModeJudge
}

// SessionStatus 表示 30 分钟判题会话的状态机取值。
type SessionStatus string

const (
	StatusSolving   SessionStatus = "SOLVING"
	StatusSolved    SessionStatus = "SOLVED"
	StatusJudging   SessionStatus = "JUDGING"
	StatusCompleted SessionStatus = "COMPLETED"
	StatusFailed    SessionStatus = "FAILED"
	StatusExpired   SessionStatus = "EXPIRED"
)

// Valid 校验判题会话状态是否合法。
func (s SessionStatus) Valid() bool {
	switch s {
	case StatusSolving, StatusSolved, StatusJudging, StatusCompleted, StatusFailed, StatusExpired:
		return true
	default:
		return false
	}
}

// ResultSource 标识结果由服务端 AI、端侧模型还是确定性规则产生。
type ResultSource string

const (
	SourceServerAI  ResultSource = "SERVER_AI"
	SourceEdgeModel ResultSource = "EDGE_MODEL"
	SourceRule      ResultSource = "RULE"
)

// Valid 校验结果来源是否合法。
func (r ResultSource) Valid() bool {
	return r == SourceServerAI || r == SourceEdgeModel || r == SourceRule
}

// CorrectionSource 标识题干 OCR 纠错来源。
type CorrectionSource string

const (
	CorrNone      CorrectionSource = "NONE"
	CorrEdgeModel CorrectionSource = "EDGE_MODEL"
	CorrServer    CorrectionSource = "SERVER_HARNESS"
)

// Valid 校验纠错来源是否合法。
func (c CorrectionSource) Valid() bool {
	return c == CorrNone || c == CorrEdgeModel || c == CorrServer
}

const (
	// DefaultSessionTTL 约定判题会话与 Redis 临时参考解有效期为 30 分钟。
	DefaultSessionTTL = 30 * time.Minute
	// MaxImageBytes 强制单张题图/解答图不超过 5 MB。
	MaxImageBytes = 5 << 20
	// MaxQuestionRunes 限制入库题干最大字符数。
	MaxQuestionRunes = 64 << 10
	// MaxAnswerRunes 限制解答与解析文本最大字符数。
	MaxAnswerRunes = 64 << 10
	// MaxTags 限制单题知识点标签数量上限。
	MaxTags = 8
	// DefaultPageSize 与 MaxPageSize 控制题记录分页边界。
	DefaultPageSize = 20
	MaxPageSize     = 100
)

// ProblemRecord 表示持久化在 MySQL problem_records 中的长期业务事实。
// 在 SOLVE 阶段 answer_text 留空且不保存临时参考解。
type ProblemRecord struct {
	PublicID             string           `json:"publicId"`
	UserID               string           `json:"userId"`
	SpaceID              string           `json:"spaceId"`
	Mode                 Mode             `json:"mode"`
	JudgeSessionID       string           `json:"judgeSessionId,omitempty"`
	RawQuestionText      string           `json:"rawQuestionText,omitempty"`
	QuestionText         string           `json:"questionText"`
	AnswerText           string           `json:"answerText"`
	CorrectionSource     CorrectionSource `json:"correctionSource"`
	CorrectionConfidence *float64         `json:"correctionConfidence,omitempty"`
	IsCorrect            *bool            `json:"isCorrect,omitempty"`
	Score                *int             `json:"score,omitempty"`
	KnowledgeTags        []string         `json:"knowledgeTags"`
	ResultSource         ResultSource     `json:"resultSource"`
	CreatedAt            time.Time        `json:"createdAt"`
	UpdatedAt            time.Time        `json:"updatedAt"`
}

// JudgeSession 表示 30 分钟可选第二步判题窗口的服务端会话记录。
type JudgeSession struct {
	PublicID        string        `json:"publicId"`
	UserID          string        `json:"userId"`
	SpaceID         string        `json:"spaceId"`
	ProblemRecordID string        `json:"problemRecordId"`
	QuestionText    string        `json:"questionText"`
	Status          SessionStatus `json:"status"`
	ExpiresAt       time.Time     `json:"expiresAt"`
	CreatedAt       time.Time     `json:"createdAt"`
	UpdatedAt       time.Time     `json:"updatedAt"`
}

// OCRInput 承载单张题目或解答图片 OCR 识别入参（原始字节仅在内存流转）。
type OCRInput struct {
	ActorID   string
	RequestID string
	Image     []byte
	MimeType  string
}

// OCRResult 表示服务端 OCR 识别响应载荷。
type OCRResult struct {
	Text          string  `json:"text"`
	Engine        string  `json:"engine"`
	Model         string  `json:"model"`
	Confidence    float64 `json:"confidence"`
	MinConfidence float64 `json:"minConfidence"`
	InferenceMs   float64 `json:"inferenceMs"`
}

// SolveInput 承载拍照解题入参；用户与激活空间由服务端依据 JWT 派生。
type SolveInput struct {
	ActorID       string
	RequestID     string
	Image         []byte
	MimeType      string
	ClientOCRText string
}

// JudgeInput 承载可选第二步手写解答判题入参。
type JudgeInput struct {
	ActorID        string
	RequestID      string
	JudgeSessionID string
	Image          []byte
	MimeType       string
	ClientOCRText  string
}

// Solution 表示单步拍照解题返回给客户端的结构化解答。
type Solution struct {
	Answer        string   `json:"answer"`
	Analysis      string   `json:"analysis"`
	KnowledgeTags []string `json:"knowledgeTags"`
}

// SolveResult 表示拍照解题成功后的响应载荷。
type SolveResult struct {
	Mode            Mode         `json:"mode"`
	ProblemRecordID string       `json:"problemRecordId"`
	JudgeSessionID  string       `json:"judgeSessionId"`
	QuestionText    string       `json:"questionText"`
	Solution        Solution     `json:"solution"`
	ExpiresAt       time.Time    `json:"expiresAt"`
	ResultSource    ResultSource `json:"resultSource"`
}

// JudgeResult 表示第二步判题完成后的响应载荷。
type JudgeResult struct {
	Mode            Mode         `json:"mode"`
	ProblemRecordID string       `json:"problemRecordId"`
	JudgeSessionID  string       `json:"judgeSessionId"`
	IsCorrect       bool         `json:"isCorrect"`
	Score           int          `json:"score"`
	ErrorType       string       `json:"errorType"`
	Explanation     string       `json:"explanation"`
	Analysis        string       `json:"analysis"`
	KnowledgeTags   []string     `json:"knowledgeTags"`
	ResultSource    ResultSource `json:"resultSource"`
}

// StreamEvent 表示拍照解题或判题过程中透传的非终态 SSE 事件。
type StreamEvent struct {
	Event string
	Stage string
	Field string
	Delta string
}

// StreamEmitter 供接入层接收拍照流式中间事件。
type StreamEmitter func(StreamEvent) error

// ListFilter 控制题记录分页查询参数。
type ListFilter struct {
	Page int
	Size int
}

var allowedMimes = map[string]string{
	"image/jpeg": "image/jpeg",
	"image/jpg":  "image/jpeg",
	"image/png":  "image/png",
	"image/webp": "image/webp",
}

func normalizeMime(raw string) (string, bool) {
	v, ok := allowedMimes[strings.ToLower(strings.TrimSpace(raw))]
	return v, ok
}
