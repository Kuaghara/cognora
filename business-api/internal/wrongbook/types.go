// Package wrongbook implements user-scoped wrong-book and mastery summaries.
package wrongbook

import "time"

const (
	MaxListLimit               = 100
	DefaultListLimit           = 20
	SourcePhoto         Source = "PHOTO"
	SourceRecite        Source = "RECITE"
	SourceManual        Source = "MANUAL"
	DefaultKnowledgeTag        = "未分类"
	MinPriority                = 1
	MaxPriority                = 5
)

type Source string

type Entry struct {
	PublicID       string
	UserID         string
	SpaceID        string
	ItemID         string
	KnowledgeTag   string
	Source         Source
	SourceRecordID string
	QuestionText   string
	WrongAnswer    string
	CorrectAnswer  string
	Note           string
	Priority       int
	ErrorCount     int
	IsDeleted      bool
	CreatedAt      time.Time
	UpdatedAt      time.Time
}

type ListOptions struct {
	Offset int
	Limit  int
	Tag    string
}

type ListPage struct {
	Items   []Entry
	Offset  int
	Limit   int
	HasMore bool
}

type KnowledgeTag struct {
	UserID       string
	KnowledgeTag string
	MasteryLevel int
	WrongCount   int
	UpdatedAt    time.Time
}

type AddInput struct {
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

type AddManualInput struct {
	KnowledgeTag  string
	QuestionText  string
	WrongAnswer   string
	CorrectAnswer string
	Priority      int
}

type UpdateInput struct {
	KnowledgeTag *string
	Priority     *int
	Note         *string
}
