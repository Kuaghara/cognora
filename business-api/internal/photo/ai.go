package photo

import (
	"context"
	"time"
)

// Processor is the injected ai-service boundary. It maps to PhotoSolve and
// PhotoJudge. The adapter is responsible for RapidOCR and the multimodal model;
// intermediate OCR deltas never cross into business logic. ClientOCRText is an
// optional hint already produced on-device. The temporary reference solution is
// owned by ai-redis under JudgeSessionID and must not be returned here.
type Processor interface {
	Solve(context.Context, SolveAIRequest) (SolveAIResult, error)
	Judge(context.Context, JudgeAIRequest) (JudgeAIResult, error)
}

// ReferenceRestorer writes an exported temporary solution into ai-redis.
// It is used only by the startup historical migration.
type ReferenceRestorer interface {
	RestoreReference(context.Context, ReferenceRestore) error
}

// ReferenceRestore is scoped by the original user, space, and judge session.
type ReferenceRestore struct {
	RequestID       string
	ProblemRecordID string
	JudgeSessionID  string
	ActorUserID     string
	SpaceID         string
	QuestionText    string
	Answer          string
	Analysis        string
	KnowledgeTags   []string
	ResultSource    ResultSource
	ExpiresAt       time.Time
}

// StreamEvent is a non-terminal progress or text event from ai-service.
type StreamEvent struct {
	Event string
	Stage string
	Field string
	Delta string
}

// StreamEmitter forwards one non-terminal event to the public SSE transport.
type StreamEmitter func(StreamEvent) error

// StreamingProcessor is implemented by adapters that can preserve native
// progress and delta events instead of buffering the entire model response.
type StreamingProcessor interface {
	SolveStream(context.Context, SolveAIRequest, StreamEmitter) (SolveAIResult, error)
	JudgeStream(context.Context, JudgeAIRequest, StreamEmitter) (JudgeAIResult, error)
}

// SolveAIRequest is the business-owned identity and input for PhotoSolve.
type SolveAIRequest struct {
	RequestID       string
	ProblemRecordID string
	JudgeSessionID  string
	ActorUserID     string
	SpaceID         string
	Image           []byte
	MimeType        string
	ClientOCRText   string
}

// SolveAIResult is the schema-validated PhotoSolve result. RawQuestionText and
// correction metadata are audit facts; no reference solution is included.
type SolveAIResult struct {
	RawQuestionText      string
	QuestionText         string
	Answer               string
	Analysis             string
	KnowledgeTags        []string
	JudgeSessionID       string
	ResultSource         ResultSource
	CorrectionSource     CorrectionSource
	CorrectionConfidence *float64
}

// ReferenceLoader is implemented by processors that can read the same TTL-bound
// reference solution used by PhotoJudge. It is called only when an idempotent
// PhotoSolve replay needs content omitted from the redacted business snapshot.
type ReferenceLoader interface {
	LoadReference(context.Context, ReferenceRequest) (ReferenceResult, error)
}

// ReferenceRequest is scoped by the original user, space and judge session.
type ReferenceRequest struct {
	RequestID       string
	ProblemRecordID string
	JudgeSessionID  string
	ActorUserID     string
	SpaceID         string
}

// ReferenceResult is temporary AI-derived content restored from ai-redis.
type ReferenceResult struct {
	QuestionText  string
	Answer        string
	Analysis      string
	KnowledgeTags []string
}

// JudgeAIRequest asks PhotoJudge to compare an answer against the temporary
// reference solution already stored in ai-redis for JudgeSessionID.
type JudgeAIRequest struct {
	RequestID       string
	ProblemRecordID string
	JudgeSessionID  string
	ActorUserID     string
	SpaceID         string
	QuestionText    string
	Image           []byte
	MimeType        string
	ClientOCRText   string
}

// JudgeAIResult is the schema-validated PhotoJudge result.
type JudgeAIResult struct {
	IsCorrect     bool
	Score         int
	ErrorType     string
	Explanation   string
	Analysis      string
	KnowledgeTags []string
	ResultSource  ResultSource
}
