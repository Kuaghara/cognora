// Package wrongbook 实现错题本 CRUD、0012_0013 分段标识、同源计数合并、
// 知识点掌握度汇总、独立于 Redis TTL 的拍照收藏与 F07 OCR 题干纠错逻辑。
package wrongbook

import "time"

// Source 表示错题来源类型。
type Source string

const (
	SourcePhoto  Source = "PHOTO"
	SourceRecite Source = "RECITE"
	SourceManual Source = "MANUAL"
)

// Valid 校验错题来源枚举是否合法。
func (s Source) Valid() bool {
	return s == SourcePhoto || s == SourceRecite || s == SourceManual
}

// SortBy 控制错题列表排序策略。
type SortBy string

const (
	SortPriority SortBy = "PRIORITY"
	SortRecent   SortBy = "RECENT"
)

// Valid 校验错题排序方式是否合法。
func (s SortBy) Valid() bool {
	return s == SortPriority || s == SortRecent
}

// TextKind 表示 OCR 题干纠错的目标文本类型。
type TextKind string

const (
	KindQuestion TextKind = "QUESTION"
	KindAnswer   TextKind = "ANSWER"
	KindNote     TextKind = "NOTE"
)

// Valid 校验文本纠错目标类型是否合法。
func (k TextKind) Valid() bool {
	return k == KindQuestion || k == KindAnswer || k == KindNote
}

// CorrType 表示 F07 允许自动应用的低风险 OCR 纠错类别。
type CorrType string

const (
	CorrTypo   CorrType = "TYPO"
	CorrPunct  CorrType = "PUNCTUATION"
	CorrFormat CorrType = "FORMAT"
)

// Valid 校验纠错类型是否落在 TYPO / PUNCTUATION / FORMAT 白名单内。
func (t CorrType) Valid() bool {
	return t == CorrTypo || t == CorrPunct || t == CorrFormat
}

const (
	DefaultTag      = "未分类"
	MinPriority     = 1
	MaxPriority     = 5
	DefaultPriority = 3
	DefaultPageSize = 20
	MaxPageSize     = 100
	MaxToolLimit    = 50
	MaxTagsList     = 200
	AutoApplyConf   = 0.90

	MaxTagRunes     = 128
	MaxTextRunes    = 100000
	MaxCleanupRunes = 20000
	MaxNoteRunes    = 2000
)

// Entry 表示错题本中的单条记录（对外使用 0012_0013 规范分段 publicId）。
type Entry struct {
	PublicID       string    `json:"publicId"`
	UserID         string    `json:"userId"`
	SpaceID        string    `json:"spaceId"`
	ItemID         string    `json:"itemId"`
	KnowledgeTag   string    `json:"knowledgeTag"`
	Source         Source    `json:"source"`
	SourceRecordID string    `json:"sourceRecordId"`
	QuestionText   string    `json:"questionText"`
	WrongAnswer    string    `json:"wrongAnswer"`
	CorrectAnswer  string    `json:"correctAnswer"`
	Note           string    `json:"note"`
	Priority       int       `json:"priority"`
	ErrorCount     int       `json:"errorCount"`
	IsDeleted      bool      `json:"-"`
	CreatedAt      time.Time `json:"createdAt"`
	UpdatedAt      time.Time `json:"updatedAt"`
}

// ListFilter 控制错题分页查询与知识点筛选。
type ListFilter struct {
	Page         int
	Size         int
	KnowledgeTag string
	Sort         SortBy
}

// ToolQuery 为 internal/tool wrongbook_query 提供的只读查询入参。
type ToolQuery struct {
	Sort         SortBy
	KnowledgeTag string
	Limit        int
}

// KnowledgeTag 表示用户的知识点与错题掌握度统计。
type KnowledgeTag struct {
	UserID       string    `json:"userId"`
	KnowledgeTag string    `json:"knowledgeTag"`
	MasteryLevel int       `json:"masteryLevel"`
	WrongCount   int       `json:"wrongCount"`
	UpdatedAt    time.Time `json:"updatedAt"`
}

// AddIn 表示通用错题写入入参。
type AddIn struct {
	ItemID         string
	KnowledgeTag   string
	Source         Source
	SourceRecordID string
	QuestionText   string
	WrongAnswer    string
	CorrectAnswer  string
	Note           string
	Priority       int
}

// ManualAddIn 表示手工新增错题入参。
type ManualAddIn struct {
	KnowledgeTag  string
	QuestionText  string
	WrongAnswer   string
	CorrectAnswer string
	Note          string
	Priority      int
}

// PhotoAddIn 表示拍照结果加入错题本入参（直接落库，完全不依赖 30m Redis photo_ref TTL）。
type PhotoAddIn struct {
	ItemID         string
	KnowledgeTag   string
	SourceRecordID string
	QuestionText   string
	WrongAnswer    string
	CorrectAnswer  string
	Note           string
	Priority       int
}

// ReciteAddIn 表示背诵用户确认后加入错题本入参。
type ReciteAddIn struct {
	ItemID         string
	KnowledgeTag   string
	SourceRecordID string
	QuestionText   string
	WrongAnswer    string
	CorrectAnswer  string
	Note           string
	Priority       int
}

// UpdateIn 表示错题本局部更新入参（仅允许调整 knowledgeTag、priority 与 note）。
type UpdateIn struct {
	KnowledgeTag *string
	Priority     *int
	Note         *string
}

// CleanupIn 表示 F07 OCR 题干纠错请求入参。
type CleanupIn struct {
	RequestID      string
	RawText        string
	SourceRecordID string
	TextKind       TextKind
}

// TextCorrection 表示单条 OCR 文本纠错差异项。
type TextCorrection struct {
	From string `json:"from"`
	To   string `json:"to"`
	Type string `json:"type"`
}

// CleanupResult 表示 F07 OCR 纠错结果；confidence >= 0.90 且低风险时自动应用，否则返回差异待确认。
type CleanupResult struct {
	RawText           string           `json:"rawText"`
	CorrectedText     string           `json:"correctedText"`
	Corrections       []TextCorrection `json:"corrections"`
	Confidence        float64          `json:"confidence"`
	Source            string           `json:"source"`
	CorrectionSource  string           `json:"correctionSource"`
	NeedsConfirmation bool             `json:"needsConfirmation"`
	AutoApplied       bool             `json:"autoApplied"`
}

// ConfirmCleanupIn 表示用户人工确认低置信度 OCR 纠错差异后的提交入参。
type ConfirmCleanupIn struct {
	SourceRecordID string
	CorrectedText  string
}
