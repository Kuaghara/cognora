// Package recite implements user- and space-scoped recitation articles,
// deterministic ASR comparison, optional AI review, and confirmed check records.
package recite

import "time"

const (
	// SourceManual identifies an article entered by the user.
	SourceManual ArticleSource = "MANUAL"
	// SourceMaterial identifies an article derived from a reading material.
	SourceMaterial ArticleSource = "MATERIAL"
)

const (
	// SuggestionRule means only deterministic rule suggestions were used.
	SuggestionRule SuggestionSource = "RULE"
	// SuggestionServerAI means the server AI supplied the final suggestion.
	SuggestionServerAI SuggestionSource = "SERVER_AI"
	// SuggestionHybrid combines deterministic and AI suggestions.
	SuggestionHybrid SuggestionSource = "HYBRID"
)

const (
	// ComparisonVersion identifies the deterministic comparison algorithm.
	ComparisonVersion = "align-v1"
	// LowAccuracyThreshold is the fixed low-accuracy boundary.
	LowAccuracyThreshold = 90.0
	// ReviewMinAccuracy is inclusive.
	ReviewMinAccuracy = 85.0
	// ReviewMaxAccuracy is exclusive.
	ReviewMaxAccuracy = 95.0

	DefaultArticlePageSize = 50
	MaxArticlePageSize     = 100
	DefaultSessionTTL      = 30 * time.Minute
	CheckFinishLease       = 2 * time.Minute

	MaxArticleTitleRunes   = 200
	MaxArticleContentRunes = 50000
	MaxASRTextRunes        = 50000
	MaxSuggestionRunes     = 2000
	MaxIdempotencyKeyRunes = 128
	MaxSessionIDAttempts   = 3
	MaxRecordIDAttempts    = 3
)

// ArticleSource records how a recite article was created.
type ArticleSource string

// SuggestionSource records which layer supplied the final suggestion.
type SuggestionSource string

// Article is a user- and space-scoped recitation text.
type Article struct {
	PublicID         string
	UserID           string
	SpaceID          string
	Title            string
	Content          string
	SourceType       ArticleSource
	SourceMaterialID string
	SourceSectionID  string
	IsBuiltin        bool
	IsDeleted        bool
	CreatedAt        time.Time
	UpdatedAt        time.Time
}

// ArticleListOptions controls deterministic article pagination.
type ArticleListOptions struct {
	Offset int
	Limit  int
}

// ArticlePage is one page of active articles.
type ArticlePage struct {
	Items   []Article
	Offset  int
	Limit   int
	HasMore bool
}

// CreateArticleInput contains client-controlled article fields. Ownership and
// the active space are derived from the authenticated actor by the service.
type CreateArticleInput struct {
	Title            string
	Content          string
	SourceType       ArticleSource
	SourceMaterialID string
	SourceSectionID  string
}

// UpdateArticleInput is a partial article patch. Source provenance and the
// built-in flag are immutable after creation.
type UpdateArticleInput struct {
	Title   *string
	Content *string
}

// ASRResult is the final transcript produced by the ASR port. Business code,
// not the ASR provider, owns normalization, alignment, and scoring.
type ASRResult struct {
	Text               string
	Confidence         float64
	LowConfidenceWords []string
}

// StreamEvent is a non-terminal progress or delta from recite finalization.
type StreamEvent struct {
	Event string
	Stage string
	Field string
	Delta string
}

// StreamEmitter forwards one non-terminal recite event to public SSE.
type StreamEmitter func(StreamEvent) error

// CheckStatus is the durable recite check state-machine value.
type CheckStatus string

const (
	CheckStatusActive    CheckStatus = "ACTIVE"
	CheckStatusFinishing CheckStatus = "FINISHING"
	CheckStatusFinished  CheckStatus = "FINISHED"
	CheckStatusConfirmed CheckStatus = "CONFIRMED"
	CheckStatusCancelled CheckStatus = "CANCELLED"
	CheckStatusExpired   CheckStatus = "EXPIRED"
)

// StoredCheckSession is a repository snapshot used by the stateless service.
// Transcript and Result are populated when available; both are copies and may
// be mutated by callers without touching repository state.
type StoredCheckSession struct {
	Check      CheckSession
	Status     CheckStatus
	Transcript *ASRResult
	Result     *CheckResult
}

// ComparisonResult is the deterministic comparison of target and ASR text.
type ComparisonResult struct {
	Accuracy           float64
	MissingWords       []string
	WrongWords         []string
	LowConfidenceWords []string
	NormalizedASRText  string
	ComparisonVersion  string
}

// ReviewRequest is sent only when the deterministic accuracy falls in
// [ReviewMinAccuracy, ReviewMaxAccuracy).
type ReviewRequest struct {
	UserID             string
	SpaceID            string
	SessionID          string
	ArticlePublicID    string
	TargetText         string
	ASRText            string
	ASRConfidence      float64
	DeterministicScore float64
	Comparison         ComparisonResult
}

// ReviewResult is an optional semantic suggestion. Accuracy and comparison
// results are never accepted from the AI layer.
type ReviewResult struct {
	Suggestion         string
	MissingWords       []string
	WrongWords         []string
	LowConfidenceWords []string
}

// CheckSession is the transport-facing handle for one recite attempt. Its
// target text is captured at start so later article edits cannot change a run.
type CheckSession struct {
	SessionID       string
	ArticlePublicID string
	ArticleTitle    string
	TargetText      string
	StartedAt       time.Time
	ExpiresAt       time.Time
}

// CheckResult is computed at finish and remains immutable while the user
// decides whether to confirm it.
type CheckResult struct {
	SessionID          string
	ArticlePublicID    string
	ArticleTitle       string
	TargetText         string
	ASRText            string
	NormalizedASRText  string
	ASRConfidence      float64
	Accuracy           float64
	MissingWords       []string
	WrongWords         []string
	LowConfidenceWords []string
	Suggestion         string
	LowAccuracy        bool
	ComparisonVersion  string
	SuggestionSource   SuggestionSource
	FinishedAt         time.Time
}

// Record is a confirmed recite result persisted in business_db.
type Record struct {
	PublicID           string
	UserID             string
	SpaceID            string
	ArticlePublicID    string
	SessionID          string
	IdempotencyKeyHash string
	RequestHash        string
	ArticleTitle       string
	TargetText         string
	ASRText            string
	NormalizedASRText  string
	ASRConfidence      *float64
	Accuracy           float64
	MissingWords       []string
	WrongWords         []string
	LowConfidenceWords []string
	Suggestion         string
	LowAccuracy        bool
	ComparisonVersion  string
	SuggestionSource   SuggestionSource
	CreatedAt          time.Time
}
