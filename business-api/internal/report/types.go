package report

import "time"

type DailyStat struct {
	Date            string
	ProblemCount    int
	CorrectCount    int
	ReciteCount     int
	AverageAccuracy float64
}

type KnowledgeTagStat struct {
	KnowledgeTag string
	ProblemCount int
	WrongCount   int
}

type WeeklyReport struct {
	UserID          string
	SpaceID         string
	WeekStart       time.Time
	WeekEnd         time.Time
	ProblemCount    int
	CorrectCount    int
	ReciteCount     int
	AverageAccuracy float64
	Daily           []DailyStat
	KnowledgeTags   []KnowledgeTagStat
}

type Interpretation struct {
	Text   string
	Source string
}
