// Package report 提供近 7 天学习周报的实时 SQL 聚合、AI 流式解读与一次性文本生成。
package report

import "time"

const (
	// WindowDays 定义周报固定聚合的自然日天数（CST 口径）。
	WindowDays = 7
	// MaxPromptRunes 限制一次性文本生成提示词长度。
	MaxPromptRunes = 8000
	// MaxContextRunes 限制一次性文本生成上下文长度。
	MaxContextRunes = 20000
)

// Source 表示周报解读或文本结果的生成来源。
type Source string

const (
	// SourceServerAI 表示由服务端 ai-service 生成。
	SourceServerAI Source = "SERVER_AI"
	// SourceRule 表示由本地规则摘要兜底生成。
	SourceRule Source = "RULE"
)

// Valid 校验来源枚举是否合法。
func (s Source) Valid() bool {
	return s == SourceServerAI || s == SourceRule
}

// FeatureScene 表示一次性学习文本生成的业务场景。
type FeatureScene string

const (
	// SceneSummary 表示学习总结。
	SceneSummary FeatureScene = "learning_summary"
	// SceneRemark 表示学习评语。
	SceneRemark FeatureScene = "learning_remark"
)

// Valid 校验一次性文本生成场景是否合法。
func (s FeatureScene) Valid() bool {
	return s == SceneSummary || s == SceneRemark
}

// DailyStat 记录单个 CST 自然日内的学习统计分布。
type DailyStat struct {
	Date               string  `json:"date"`
	ProblemCount       int     `json:"problemCount"`
	CorrectCount       int     `json:"correctCount"`
	ReciteCount        int     `json:"reciteCount"`
	AverageAccuracy    float64 `json:"averageAccuracy"`
	TaskCount          int     `json:"taskCount"`
	CompletedTaskCount int     `json:"completedTaskCount"`
	WrongCount         int     `json:"wrongCount"`
}

// KnowledgeTagStat 记录知识点维度在 7 天窗口内的做题与错题数。
type KnowledgeTagStat struct {
	KnowledgeTag string `json:"knowledgeTag"`
	ProblemCount int    `json:"problemCount"`
	WrongCount   int    `json:"wrongCount"`
}

// WeeklyReport 是纯实时 SQL 聚合产出的 7 天学习周报（不依赖持久化周报表）。
type WeeklyReport struct {
	UserID             string             `json:"-"`
	SpaceID            string             `json:"-"`
	WeekStart          time.Time          `json:"-"`
	WeekEnd            time.Time          `json:"-"`
	WeekStartDate      string             `json:"weekStart"`
	WeekEndDate        string             `json:"weekEnd"`
	PlanCount          int                `json:"planCount"`
	CompletedPlanCount int                `json:"completedPlanCount"`
	TaskCount          int                `json:"taskCount"`
	CompletedTaskCount int                `json:"completedTaskCount"`
	ProblemCount       int                `json:"problemCount"`
	CorrectCount       int                `json:"correctCount"`
	ReciteCount        int                `json:"reciteCount"`
	AverageAccuracy    float64            `json:"averageAccuracy"`
	WrongCount         int                `json:"wrongCount"`
	Daily              []DailyStat        `json:"daily"`
	KnowledgeTags      []KnowledgeTagStat `json:"knowledgeTags"`
}

// QueryOpts 控制内部工具与接口查询周报时的可选窗口与知识点过滤。
type QueryOpts struct {
	WeekStart    *time.Time
	KnowledgeTag string
}

// StreamEvent 表示脱离 HTTP 层的周报解读或一次性文本流事件，供接入层写入 SSEWriter。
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

// Interpretation 表示周报 AI/规则解读最终结果。
type Interpretation struct {
	Text   string `json:"text"`
	Source Source `json:"source"`
}

// FeatureTextInput 描述学习总结/评语一次性文本流生成入参。
type FeatureTextInput struct {
	Scene   FeatureScene
	Prompt  string
	Context string
}

// FeatureTextResult 表示一次性文本流生成最终文本。
type FeatureTextResult struct {
	Text   string `json:"text"`
	Source Source `json:"source"`
}
