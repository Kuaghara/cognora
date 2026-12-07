// Package reading 管理只读物化学习资料、分段锚点定位、阅读进度持久化与彻底无状态的快捷 AI 问答流。
package reading

import "time"

const (
	// MaxSelectedRunes 限制快捷 AI 选中文本最大字符数。
	MaxSelectedRunes = 20000
	// MaxQuestionRunes 限制快捷 AI 追问文本最大字符数。
	MaxQuestionRunes = 8000
	// MaxHistoryTurns 限制前端浮窗随请求传入的无状态历史消息条数。
	MaxHistoryTurns = 20
	// MaxHistoryRunes 限制单条浮窗历史消息的最大字符数。
	MaxHistoryRunes = 4000
	// MaxPageSize 限制资料分页单页最大条数。
	MaxPageSize = 100
	// MaxSectionsPerMat 限制单篇资料单次读取的章节上限。
	MaxSectionsPerMat = 500
)

// SourceType 表示阅读资料来源类型。
type SourceType string

const (
	// SourceOfficial 表示官方或空间精选物化资料。
	SourceOfficial SourceType = "OFFICIAL"
	// SourceImported 表示导入资料（本轮仅保留只读兼容枚举）。
	SourceImported SourceType = "IMPORTED"
)

// Valid 校验资料来源枚举是否合法。
func (s SourceType) Valid() bool {
	return s == SourceOfficial || s == SourceImported
}

// ParseStatus 表示资料解析物化状态。
type ParseStatus string

const (
	StatusPending ParseStatus = "PENDING"
	StatusParsing ParseStatus = "PARSING"
	StatusReady   ParseStatus = "READY"
	StatusFailed  ParseStatus = "FAILED"
)

// Valid 校验资料解析状态枚举是否合法。
func (s ParseStatus) Valid() bool {
	return s == StatusPending || s == StatusParsing || s == StatusReady || s == StatusFailed
}

// QuickAction 表示无状态阅读器快捷 AI 浮窗支持的操作类型。
type QuickAction string

const (
	ActionExplain       QuickAction = "EXPLAIN"
	ActionSummary       QuickAction = "SUMMARY"
	ActionTranslate     QuickAction = "TRANSLATE"
	ActionExtractPoints QuickAction = "EXTRACT_POINTS"
	ActionCreateRecite  QuickAction = "CREATE_RECITATION"
	ActionCustom        QuickAction = "CUSTOM"
)

// Valid 校验快捷 AI 操作枚举是否合法。
func (a QuickAction) Valid() bool {
	switch a {
	case ActionExplain, ActionSummary, ActionTranslate,
		ActionExtractPoints, ActionCreateRecite, ActionCustom:
		return true
	default:
		return false
	}
}

// Material 表示只读物化阅读资料元数据及当前用户进度。
type Material struct {
	PublicID        string
	Title           string
	Summary         string
	SourceType      SourceType
	ParseStatus     ParseStatus
	Version         int
	ProgressPercent float64
	UpdatedAt       time.Time
}

// Section 表示资料内有序、带稳定锚点的只读正文分段。
type Section struct {
	PublicID string
	Index    int
	PageNo   int
	Title    string
	Text     string
	Anchor   string
}

// Content 表示定位到某一章节后的前后邻接只读正文视图。
type Content struct {
	Material Material
	Previous *Section
	Current  Section
	Next     *Section
	Progress float64
}

// Progress 表示用户在单篇资料上的阅读进度检查点。
type Progress struct {
	MaterialID string
	SectionID  string
	Anchor     string
	Percent    float64
	UpdatedAt  time.Time
}

// ProgressInput 描述保存阅读进度的入参。
type ProgressInput struct {
	Anchor  string
	Percent float64
}

// ReaderContext 是经后端归属与锚点校验后的受信任选段上下文。
type ReaderContext struct {
	Material     Material
	PreviousText string
	SelectedText string
	NextText     string
	Anchor       string
}

// ChatMessage 表示客户端浮窗本地维护的一条无状态对话历史。
type ChatMessage struct {
	Role    string
	Content string
}

// QuickAIInput 描述彻底无状态的快捷 AI 浮窗请求（无服务端会话、无 save-to-assistant）。
type QuickAIInput struct {
	Anchor       string
	SelectedText string
	Action       QuickAction
	Question     string
	Messages     []ChatMessage
}

// QuickAIResult 表示快捷 AI 流式回答汇总结果。
type QuickAIResult struct {
	Reply  string
	Anchor string
	Action QuickAction
}

// StreamEvent 表示脱离 HTTP 层的快捷 AI 流事件，供接入层写入 SSEWriter。
type StreamEvent struct {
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
