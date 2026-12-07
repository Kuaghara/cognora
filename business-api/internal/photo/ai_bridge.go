package photo

import (
	"context"
	"encoding/json"
	"math"
	"strings"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

type solvePayload struct {
	RawQuestionText      string
	QuestionText         string
	Answer               string
	Analysis             string
	KnowledgeTags        []string
	ResultSource         ResultSource
	CorrectionSource     CorrectionSource
	CorrectionConfidence *float64
}

type judgePayload struct {
	IsCorrect     bool
	Score         int
	ErrorType     string
	Explanation   string
	Analysis      string
	KnowledgeTags []string
	ResultSource  ResultSource
}

type wireSolve struct {
	QuestionText  string   `json:"questionText"`
	Answer        string   `json:"answer"`
	Analysis      string   `json:"analysis"`
	KnowledgeTags []string `json:"knowledgeTags"`
	ResultSource  string   `json:"resultSource"`
}

type wireJudge struct {
	IsCorrect     bool     `json:"isCorrect"`
	Score         float64  `json:"score"`
	ErrorType     string   `json:"errorType"`
	Explanation   string   `json:"explanation"`
	Analysis      string   `json:"analysis"`
	KnowledgeTags []string `json:"knowledgeTags"`
	ResultSource  string   `json:"resultSource"`
}

func (s *Service) runSolveAI(
	ctx context.Context,
	req ai.PhotoSolveReq,
	emit StreamEmitter,
) (solvePayload, error) {
	var finalJSON string
	var streamErr error
	err := s.ai.PhotoSolve(ctx, req, func(ev ai.FeatureEvent) error {
		switch ev.Event {
		case "meta", "progress", "delta":
			return forwardEvent(emit, ev)
		case "final":
			finalJSON = ev.ResultJSON
		case "cancelled":
			streamErr = context.Canceled
		case "error":
			streamErr = mapFeatureErr(ev.ErrorCode, ev.ErrorMessage)
		}
		return nil
	})
	if err != nil {
		return solvePayload{}, err
	}
	if streamErr != nil {
		return solvePayload{}, streamErr
	}
	if strings.TrimSpace(finalJSON) == "" {
		return solvePayload{}, ErrAISchema
	}
	var w wireSolve
	if err := json.Unmarshal([]byte(finalJSON), &w); err != nil {
		return solvePayload{}, ErrAISchema.WithCause(err)
	}
	return normalizeSolve(w)
}

func (s *Service) runJudgeAI(
	ctx context.Context,
	req ai.PhotoJudgeReq,
	emit StreamEmitter,
) (judgePayload, error) {
	var finalJSON string
	var streamErr error
	err := s.ai.PhotoJudge(ctx, req, func(ev ai.FeatureEvent) error {
		switch ev.Event {
		case "meta", "progress", "delta":
			return forwardEvent(emit, ev)
		case "final":
			finalJSON = ev.ResultJSON
		case "cancelled":
			streamErr = context.Canceled
		case "error":
			streamErr = mapFeatureErr(ev.ErrorCode, ev.ErrorMessage)
		}
		return nil
	})
	if err != nil {
		return judgePayload{}, err
	}
	if streamErr != nil {
		return judgePayload{}, streamErr
	}
	if strings.TrimSpace(finalJSON) == "" {
		return judgePayload{}, ErrAISchema
	}
	var w wireJudge
	if err := json.Unmarshal([]byte(finalJSON), &w); err != nil {
		return judgePayload{}, ErrAISchema.WithCause(err)
	}
	return normalizeJudge(w)
}

func forwardEvent(emit StreamEmitter, ev ai.FeatureEvent) error {
	if emit == nil {
		return nil
	}
	return emit(StreamEvent{
		Event: ev.Event,
		Stage: ev.Stage,
		Field: ev.Field,
		Delta: ev.Delta,
	})
}

func trySolveFallback(
	ctx context.Context,
	ocrText string,
	aiErr error,
	emit StreamEmitter,
) (solvePayload, bool) {
	if !canRuleFallback(ctx, aiErr) || ocrText == "" {
		return solvePayload{}, false
	}
	fb, ok := ruleSolve(ocrText)
	if !ok {
		return solvePayload{}, false
	}
	if emit != nil {
		_ = emit(StreamEvent{Event: "progress", Stage: "rule_fallback"})
	}
	return fb, true
}

func tryJudgeFallback(
	ctx context.Context,
	qText, ocrText string,
	aiErr error,
	emit StreamEmitter,
) (judgePayload, bool) {
	if !canRuleFallback(ctx, aiErr) || ocrText == "" {
		return judgePayload{}, false
	}
	fb, ok := ruleJudge(qText, ocrText)
	if !ok {
		return judgePayload{}, false
	}
	if emit != nil {
		_ = emit(StreamEvent{Event: "progress", Stage: "rule_fallback"})
	}
	return fb, true
}

func normalizeSolve(w wireSolve) (solvePayload, error) {
	q := strings.TrimSpace(w.QuestionText)
	ans := strings.TrimSpace(w.Answer)
	if q == "" || ans == "" || utf8.RuneCountInString(q) > MaxQuestionRunes ||
		utf8.RuneCountInString(ans) > MaxAnswerRunes {
		return solvePayload{}, ErrAISchema
	}
	src := ResultSource(strings.ToUpper(strings.TrimSpace(w.ResultSource)))
	if src == "" {
		src = SourceServerAI
	}
	if !src.Valid() {
		return solvePayload{}, ErrAISchema
	}
	return solvePayload{
		RawQuestionText:  q,
		QuestionText:     q,
		Answer:           ans,
		Analysis:         strings.TrimSpace(w.Analysis),
		KnowledgeTags:    cleanTags(w.KnowledgeTags),
		ResultSource:     src,
		CorrectionSource: CorrNone,
	}, nil
}

func normalizeJudge(w wireJudge) (judgePayload, error) {
	if math.IsNaN(w.Score) || math.IsInf(w.Score, 0) || w.Score < 0 || w.Score > 100 {
		return judgePayload{}, ErrAISchema
	}
	src := ResultSource(strings.ToUpper(strings.TrimSpace(w.ResultSource)))
	if src == "" {
		src = SourceServerAI
	}
	if !src.Valid() {
		return judgePayload{}, ErrAISchema
	}
	errType := strings.TrimSpace(w.ErrorType)
	if errType == "" {
		errType = "NONE"
	}
	return judgePayload{
		IsCorrect:     w.IsCorrect,
		Score:         int(math.Round(w.Score)),
		ErrorType:     errType,
		Explanation:   strings.TrimSpace(w.Explanation),
		Analysis:      strings.TrimSpace(w.Analysis),
		KnowledgeTags: cleanTags(w.KnowledgeTags),
		ResultSource:  src,
	}, nil
}

func nonNilStrs(vals []string) []string {
	if len(vals) == 0 {
		return []string{}
	}
	return append([]string(nil), vals...)
}

func cleanTags(raw []string) []string {
	seen := make(map[string]struct{}, len(raw))
	out := make([]string, 0, len(raw))
	for _, t := range raw {
		v := strings.TrimSpace(t)
		if v == "" {
			continue
		}
		if _, dup := seen[v]; dup {
			continue
		}
		seen[v] = struct{}{}
		out = append(out, v)
		if len(out) >= MaxTags {
			break
		}
	}
	return out
}

func validateMedia(img []byte, mime, ocrText string) (string, string, error) {
	if len(img) > MaxImageBytes {
		return "", "", ErrImageTooLarge
	}
	ocr := strings.TrimSpace(ocrText)
	if utf8.RuneCountInString(ocr) > MaxQuestionRunes {
		return "", "", ErrInvalidInput
	}
	if len(img) == 0 && ocr == "" {
		return "", "", ErrInvalidInput
	}
	if len(img) > 0 {
		norm, ok := normalizeMime(mime)
		if !ok {
			return "", "", ErrInvalidInput.WithMessage("仅支持 JPEG / PNG / WebP 图片格式")
		}
		return norm, ocr, nil
	}
	return "", ocr, nil
}

func requireActor(actor string) (string, error) {
	v := strings.TrimSpace(actor)
	if v == "" {
		return "", apperr.ErrUnauthenticated
	}
	return v, nil
}

func normalizeReqID(ctx context.Context, reqID string) string {
	if v := strings.TrimSpace(reqID); v != "" {
		return v
	}
	if v := cognorautil.RequestIDFrom(ctx); v != "" {
		return v
	}
	return cognorautil.NewPrefixedID("req")
}

func mapFeatureErr(code, msg string) error {
	c := strings.ToUpper(strings.TrimSpace(code))
	switch c {
	case "CANCELLED":
		return context.Canceled
	case "OCR_EMPTY", "INVALID_ARGUMENT":
		return apperr.Invalid("未从图片中识别出有效文本，请重新拍摄")
	case "RESOURCE_EXHAUSTED":
		return apperr.RateLimited("推理队列繁忙，请稍后重试")
	case "DEADLINE_EXCEEDED":
		return apperr.UpstreamTimeout("拍照推理超时，请稍后重试", nil)
	case "UNAVAILABLE":
		return apperr.UpstreamDown("拍照推理服务暂不可用", nil)
	default:
		if msg == "" {
			msg = "拍照 AI 处理失败"
		}
		return apperr.UpstreamFailed(msg, nil)
	}
}
