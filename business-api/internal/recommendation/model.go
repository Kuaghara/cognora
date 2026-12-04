// Package recommendation 管理学习空间内的练习推荐题查询、删除与 AI/规则生成（单次 <= 5、空间上限 50）。
package recommendation

import "time"

const (
	// MinCount 与 MaxCount 约束单次推荐生成的题目数量范围。
	MinCount = 1
	MaxCount = 5
	// KeepPerSpace 约束单个学习空间内最多保留的推荐题条数。
	KeepPerSpace = 50

	// MinPriority、MaxPriority 与 DefaultPriority 约束推荐题优先级范围（1..5）。
	MinPriority     = 1
	MaxPriority     = 5
	DefaultPriority = 3

	// MaxInputTags 限制单次请求输入的知识点标签数。
	MaxInputTags = 10
	// MaxItemTags 限制单道推荐题附带的去重知识点标签数（1..8）。
	MaxItemTags = 8
)

// Source 表示推荐题的生成来源。
type Source string

const (
	// SourceAI 表示由 ai-service 生成的推荐题。
	SourceAI Source = "AI"
	// SourceRule 表示规则模板兜底生成的推荐题。
	SourceRule Source = "RULE"
)

// Valid 校验推荐来源枚举是否合法。
func (s Source) Valid() bool {
	return s == SourceAI || s == SourceRule
}

// Item 表示一条已持久化或待落库的学习空间推荐练习题。
type Item struct {
	PublicID      string
	GroupID       string
	UserID        string
	SpaceID       string
	KnowledgeTag  string
	KnowledgeTags []string
	Question      string
	AnswerText    string
	Reason        string
	Priority      int
	Source        Source
	CreatedAt     time.Time
}

// GenerateInput 描述一次推荐题生成请求。
type GenerateInput struct {
	KnowledgeTags []string
	Count         int
	Source        Source
}

// GenerateResult 描述一次推荐题生成与落库结果。
type GenerateResult struct {
	GroupID           string
	Items             []Item
	Source            Source
	DeduplicatedCount int
}
