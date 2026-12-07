// Package recite 实现背诵文章管理、WS 一次性票据消费、流式 ASR 采集、
// 拼音/音素感知加权对齐算法、85..95 语义复核与显式确认落库逻辑。
package recite

import "time"

// ArticleSource 表示背诵文章来源类型。
type ArticleSource string

const (
	SourceManual   ArticleSource = "MANUAL"
	SourceMaterial ArticleSource = "MATERIAL"
)

// Valid 校验背诵文章来源是否合法。
func (s ArticleSource) Valid() bool {
	return s == SourceManual || s == SourceMaterial
}

// SuggestionSource 标识背诵建议由规则引擎、服务端 AI 还是混合产生。
type SuggestionSource string

const (
	SuggestionRule     SuggestionSource = "RULE"
	SuggestionServerAI SuggestionSource = "SERVER_AI"
	SuggestionHybrid   SuggestionSource = "HYBRID"
)

// Valid 校验建议来源枚举是否合法。
func (s SuggestionSource) Valid() bool {
	return s == SuggestionRule || s == SuggestionServerAI || s == SuggestionHybrid
}

// CheckStatus 表示持久化背诵检查会话的状态机取值。
type CheckStatus string

const (
	StatusActive    CheckStatus = "ACTIVE"
	StatusFinishing CheckStatus = "FINISHING"
	StatusFinished  CheckStatus = "FINISHED"
	StatusConfirmed CheckStatus = "CONFIRMED"
	StatusCancelled CheckStatus = "CANCELLED"
	StatusExpired   CheckStatus = "EXPIRED"
)

// Valid 校验背诵检查会话状态是否合法。
func (s CheckStatus) Valid() bool {
	switch s {
	case StatusActive, StatusFinishing, StatusFinished, StatusConfirmed, StatusCancelled, StatusExpired:
		return true
	default:
		return false
	}
}

const (
	// WSPurposeRecite 对齐 internal/auth 签发的背诵 WebSocket 票据用途。
	WSPurposeRecite = "RECITE"
	// ComparisonVersion 标识当前确定性拼音加权对齐算法版本。
	ComparisonVersion = "align-v1"

	// LowAccuracyThreshold 低于 90% 必须标记 lowAccuracy 且需要用户显式确认入库。
	LowAccuracyThreshold = 90.0
	// ReviewMinAccuracy 与 ReviewMaxAccuracy 界定仅 [85, 95) 触发 AI 语义复核。
	ReviewMinAccuracy = 85.0
	ReviewMaxAccuracy = 95.0

	MaxComparisonRunes = 5000
	MaxAudioBytes      = 10 << 20
	MaxAudioDuration   = 120 * time.Second
	DefaultSessionTTL  = 30 * time.Minute
	FinishLeaseTTL     = 2 * time.Minute

	DefaultPageSize   = 20
	MaxPageSize       = 100
	MaxTitleRunes     = 200
	MaxContentRunes   = 50000
	MaxASRRunes       = 50000
	MaxSuggestRunes   = 2000
	MaxIdempotencyLen = 128
)

// Article 表示用户及学习空间隔离的背诵文章。
type Article struct {
	PublicID         string        `json:"publicId"`
	UserID           string        `json:"userId"`
	SpaceID          string        `json:"spaceId"`
	Title            string        `json:"title"`
	Content          string        `json:"content"`
	SourceType       ArticleSource `json:"sourceType"`
	SourceMaterialID string        `json:"sourceMaterialId,omitempty"`
	SourceSectionID  string        `json:"sourceSectionId,omitempty"`
	IsBuiltin        bool          `json:"isBuiltin"`
	IsDeleted        bool          `json:"-"`
	CreatedAt        time.Time     `json:"createdAt"`
	UpdatedAt        time.Time     `json:"updatedAt"`
}

// ArticleFilter 控制背诵文章分页查询。
type ArticleFilter struct {
	Page int
	Size int
}

// CreateArticleIn 表示新建背诵文章的入参（也供 internal/tool recite_article_create 复用）。
type CreateArticleIn struct {
	Title            string
	Content          string
	SourceType       ArticleSource
	SourceMaterialID string
	SourceSectionID  string
}

// UpdateArticleIn 表示背诵文章局部更新入参。
type UpdateArticleIn struct {
	Title   *string
	Content *string
}

// WSTicketInfo 为通过 Redis GETDEL 原子消费后的背诵 WS 鉴权信息。
type WSTicketInfo struct {
	UserID     string
	SpaceID    string
	ResourceID string
}

// ASRStreamMeta 承载流式音频采集的编码与语言元数据。
type ASRStreamMeta struct {
	RequestID    string
	MimeType     string
	Language     string
	SampleRateHz *int32
	Channels     *int32
}

// ASRPartial 表示实时语音流返回的累计部分识别片段。
type ASRPartial struct {
	Sequence   int64
	Text       string
	Confidence float64
	IsFinal    bool
}

// ASRResult 表示端侧或服务端流式 ASR 提交的最终转写文本。
type ASRResult struct {
	Text               string   `json:"asrText"`
	Confidence         float64  `json:"asrConfidence"`
	LowConfidenceWords []string `json:"lowConfidenceWords"`
}

// CheckSession 表示单次背诵检查会话，启动时快照目标文本避免后续改文影响评分。
type CheckSession struct {
	SessionID       string      `json:"sessionId"`
	ArticlePublicID string      `json:"articlePublicId"`
	ArticleTitle    string      `json:"articleTitle"`
	TargetText      string      `json:"targetText"`
	Status          CheckStatus `json:"status"`
	StartedAt       time.Time   `json:"startedAt"`
	ExpiresAt       time.Time   `json:"expiresAt"`
}

// ComparisonResult 表示确定性拼音加权对齐算法输出（AI 不可覆盖 Accuracy）。
type ComparisonResult struct {
	Accuracy           float64  `json:"accuracy"`
	MissingWords       []string `json:"missingWords"`
	WrongWords         []string `json:"wrongWords"`
	LowConfidenceWords []string `json:"lowConfidenceWords"`
	NormalizedASRText  string   `json:"normalizedAsrText"`
	ComparisonVersion  string   `json:"comparisonVersion"`
}

// SuggestedAction 表示低准确率时给前端展示的非自动建议动作。
type SuggestedAction struct {
	Type  string `json:"type"`
	Label string `json:"label"`
}

// CheckResult 表示完成比对与可选复核后的待确认结果。
type CheckResult struct {
	SessionID          string            `json:"sessionId"`
	ArticlePublicID    string            `json:"articlePublicId"`
	ArticleTitle       string            `json:"articleTitle"`
	TargetText         string            `json:"targetText"`
	ASRText            string            `json:"asrText"`
	NormalizedASRText  string            `json:"normalizedAsrText"`
	ASRConfidence      float64           `json:"asrConfidence"`
	Accuracy           float64           `json:"accuracy"`
	MissingWords       []string          `json:"missingWords"`
	WrongWords         []string          `json:"wrongWords"`
	LowConfidenceWords []string          `json:"lowConfidenceWords"`
	Suggestion         string            `json:"suggestion"`
	LowAccuracy        bool              `json:"lowAccuracy"`
	ComparisonVersion  string            `json:"comparisonVersion"`
	SuggestionSource   SuggestionSource  `json:"suggestionSource"`
	SuggestedActions   []SuggestedAction `json:"suggestedActions"`
	FinishedAt         time.Time         `json:"finishedAt"`
}

// ConfirmIn 承载确认入库参数；accuracy < 90% 时 Confirmed 必须为 true。
type ConfirmIn struct {
	IdempotencyKey string
	Confirmed      bool
}

// Record 表示已由用户确认写入 recite_records 的正式背诵记录。
type Record struct {
	PublicID           string           `json:"recordId"`
	UserID             string           `json:"userId"`
	SpaceID            string           `json:"spaceId"`
	ArticlePublicID    string           `json:"articlePublicId"`
	SessionID          string           `json:"sessionId"`
	IdempotencyKeyHash string           `json:"-"`
	RequestHash        string           `json:"-"`
	ArticleTitle       string           `json:"articleTitle"`
	TargetText         string           `json:"targetText"`
	ASRText            string           `json:"asrText"`
	NormalizedASRText  string           `json:"normalizedAsrText"`
	ASRConfidence      *float64         `json:"asrConfidence,omitempty"`
	Accuracy           float64          `json:"accuracy"`
	MissingWords       []string         `json:"missingWords"`
	WrongWords         []string         `json:"wrongWords"`
	LowConfidenceWords []string         `json:"lowConfidenceWords"`
	Suggestion         string           `json:"suggestion"`
	LowAccuracy        bool             `json:"lowAccuracy"`
	ComparisonVersion  string           `json:"comparisonVersion"`
	SuggestionSource   SuggestionSource `json:"suggestionSource"`
	CreatedAt          time.Time        `json:"createdAt"`
}

// StreamEvent 表示背诵流式比对/复核过程中的非终态 SSE 事件。
type StreamEvent struct {
	Event string
	Stage string
	Field string
	Delta string
}

// StreamEmitter 供接入层接收背诵流式中间事件。
type StreamEmitter func(StreamEvent) error

// StoredSession 聚合仓储中的背诵检查会话及其关联转写与结果快照。
type StoredSession struct {
	Session    CheckSession
	Transcript *ASRResult
	Result     *CheckResult
}
