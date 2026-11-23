// Package photo implements photo solving and optional answer judging.
package photo

import (
	"encoding/json"
	"time"
)

const (
	// ModeSolve is the completed single-step photo solve record.
	ModeSolve Mode = "SOLVE"
	// ModeJudge is the same record after the optional answer has been judged.
	ModeJudge Mode = "JUDGE"
)

const (
	// SessionSolving covers a persisted solve that has not produced a result.
	SessionSolving SessionStatus = "SOLVING"
	// SessionSolved is ready to accept an optional answer image.
	SessionSolved SessionStatus = "SOLVED"
	// SessionJudging means an answer submission currently owns the session.
	SessionJudging SessionStatus = "JUDGING"
	// SessionCompleted means the optional answer was judged successfully.
	SessionCompleted SessionStatus = "COMPLETED"
	// SessionFailed means solve/judge processing failed after a session existed.
	SessionFailed SessionStatus = "FAILED"
	// SessionExpired means the answer window elapsed.
	SessionExpired SessionStatus = "EXPIRED"
)

const (
	// ResultSourceServerAI identifies the normal ai-service result.
	ResultSourceServerAI ResultSource = "SERVER_AI"
	// ResultSourceEdgeModel identifies an on-device model result.
	ResultSourceEdgeModel ResultSource = "EDGE_MODEL"
	// ResultSourceRule identifies a deterministic rule-engine result.
	ResultSourceRule ResultSource = "RULE"
)

const (
	// CorrectionSourceNone means no OCR correction was applied.
	CorrectionSourceNone CorrectionSource = "NONE"
	// CorrectionSourceEdgeModel means the on-device model corrected OCR text.
	CorrectionSourceEdgeModel CorrectionSource = "EDGE_MODEL"
	// CorrectionSourceServerHarness means ai-service corrected OCR text.
	CorrectionSourceServerHarness CorrectionSource = "SERVER_HARNESS"
)

const (
	// DefaultJudgeSessionTTL is the answer submission window after a solve.
	DefaultJudgeSessionTTL = 30 * time.Minute
	// DefaultIdempotencyTTL bounds replayable mutation results.
	DefaultIdempotencyTTL = 24 * time.Hour
	// MaxImageBytes bounds one uploaded photo before transport overhead.
	MaxImageBytes = 20 << 20
	// MaxQuestionTextLength bounds persisted normalized question text.
	MaxQuestionTextLength = 64 << 10
	// MaxAnswerTextLength bounds temporary solution/judge text in responses.
	MaxAnswerTextLength = 64 << 10
	// MaxKnowledgeTags bounds labels returned by one photo operation.
	MaxKnowledgeTags = 8
	// MaxIdempotencyKeyLength is the HTTP header storage bound.
	MaxIdempotencyKeyLength = 128
)

// Mode is the lifecycle role of one problem record.
type Mode string

// SessionStatus is the short-lived optional judging state.
type SessionStatus string

// ResultSource records which execution path produced a result.
type ResultSource string

// CorrectionSource records who proposed OCR text correction.
type CorrectionSource string

// ProblemRecord is the long-lived business fact. It deliberately never stores
// the AI-derived reference solution used by PhotoJudge.
type ProblemRecord struct {
	PublicID             string
	UserID               string
	SpaceID              string
	Mode                 Mode
	JudgeSessionID       string
	RawQuestionText      string
	QuestionText         string
	AnswerText           string
	CorrectionSource     CorrectionSource
	CorrectionConfidence *float64
	IsCorrect            *bool
	Score                *int
	KnowledgeTags        []string
	ResultSource         ResultSource
	CreatedAt            time.Time
	UpdatedAt            time.Time
}

// JudgeSession is the server-owned optional second-step window.
type JudgeSession struct {
	PublicID        string
	UserID          string
	SpaceID         string
	ProblemRecordID string
	QuestionText    string
	Status          SessionStatus
	ExpiresAt       time.Time
	CreatedAt       time.Time
	UpdatedAt       time.Time
}

// SolveInput contains user-controlled solve fields. Identity and the active
// space are always resolved from ActorUserID.
type SolveInput struct {
	ActorUserID    string
	IdempotencyKey string
	RequestID      string
	Image          []byte
	MimeType       string
	ClientOCRText  string
}

// JudgeInput contains user-controlled optional-judge fields.
type JudgeInput struct {
	ActorUserID    string
	IdempotencyKey string
	RequestID      string
	JudgeSessionID string
	Image          []byte
	MimeType       string
	ClientOCRText  string
}

// Solution is the user-visible result of single-step photo solving.
type Solution struct {
	Answer        string
	Analysis      string
	KnowledgeTags []string
}

// SolveResult is returned immediately after a successful solve. Its idempotency
// snapshot is redacted and excludes AI/RULE reference content.
type SolveResult struct {
	Mode            Mode
	ProblemRecordID string
	JudgeSessionID  string
	QuestionText    string
	Solution        Solution
	ExpiresAt       time.Time
	ResultSource    ResultSource
}

// JudgeResult is persisted as the optional judge response snapshot.
type JudgeResult struct {
	Mode            Mode
	ProblemRecordID string
	JudgeSessionID  string
	IsCorrect       bool
	Score           int
	ErrorType       string
	Explanation     string
	Analysis        string
	KnowledgeTags   []string
	ResultSource    ResultSource
}

// IdempotencyRecord is a user-scoped mutation reservation/result snapshot.
// ResponseSnapshot is nil while the first request is still executing.
type IdempotencyRecord struct {
	Key              string
	Method           string
	Path             string
	RequestHash      string
	ResponseSnapshot json.RawMessage
	ExpiresAt        time.Time
	CreatedAt        time.Time
	UpdatedAt        time.Time
}

// IdempotencyClaim says whether this caller owns a fresh reservation or must
// replay a completed response.
type IdempotencyClaim struct {
	Acquired bool
	Record   IdempotencyRecord
}

// JudgeContext is the locked problem/session data needed to call PhotoJudge.
type JudgeContext struct {
	Problem ProblemRecord
	Session JudgeSession
}
