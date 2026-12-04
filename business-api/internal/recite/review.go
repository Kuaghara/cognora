package recite

import (
	"context"
	"encoding/json"
	"log/slog"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// FinishCheck 执行同步确定性对齐与可选 85..95 语义复核，持久化待确认结果。
func (s *Service) FinishCheck(ctx context.Context, actorID, sessionID string) (CheckResult, error) {
	return s.finishCheck(ctx, actorID, sessionID, nil)
}

// FinishCheckStream 执行流式背诵结算，透传复核进度与文本增量事件并持久化待确认结果。
func (s *Service) FinishCheckStream(
	ctx context.Context,
	actorID, sessionID string,
	emit StreamEmitter,
) (CheckResult, error) {
	return s.finishCheck(ctx, actorID, sessionID, emit)
}

func (s *Service) finishCheck(
	ctx context.Context,
	actorID, sessionID string,
	emit StreamEmitter,
) (CheckResult, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return CheckResult{}, err
	}
	sid, err := requirePublicID(sessionID)
	if err != nil {
		return CheckResult{}, err
	}
	now := s.clock.Now().UTC()
	stored, alreadyDone, err := s.repo.ClaimFinish(ctx, actor, spaceID, sid, now)
	if err != nil {
		return CheckResult{}, err
	}
	if alreadyDone && stored.Result != nil {
		return *stored.Result, nil
	}
	if stored.Transcript == nil {
		s.releaseFinish(ctx, actor, spaceID, sid)
		return CheckResult{}, ErrInvalidASR
	}

	res, err := s.evaluateRecite(ctx, evalParams{
		ActorID:   actor,
		SpaceID:   spaceID,
		SessionID: sid,
		ArticleID: stored.Session.ArticlePublicID,
		Title:     stored.Session.ArticleTitle,
		Target:    stored.Session.TargetText,
		ASR:       *stored.Transcript,
		Now:       now,
		Emit:      emit,
	})
	if err != nil {
		s.releaseFinish(ctx, actor, spaceID, sid)
		return CheckResult{}, err
	}
	if err := s.repo.SaveResult(ctx, actor, spaceID, sid, res); err != nil {
		s.releaseFinish(ctx, actor, spaceID, sid)
		return CheckResult{}, err
	}
	return res, nil
}

// ReviewText 执行无状态的即时文本比对与 85..95 可选复核（不写数据库）。
func (s *Service) ReviewText(
	ctx context.Context,
	actorID, targetText, asrText string,
	conf float64,
) (CheckResult, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return CheckResult{}, err
	}
	asr := ASRResult{Text: asrText, Confidence: conf}
	if err := validateASR(asr); err != nil {
		return CheckResult{}, err
	}
	return s.evaluateRecite(ctx, evalParams{
		ActorID: actor,
		SpaceID: spaceID,
		Target:  targetText,
		ASR:     asr,
		Now:     s.clock.Now().UTC(),
	})
}

type evalParams struct {
	ActorID   string
	SpaceID   string
	SessionID string
	ArticleID string
	Title     string
	Target    string
	ASR       ASRResult
	Now       time.Time
	Emit      StreamEmitter
}

type wireReview struct {
	Suggestion         string   `json:"suggestion"`
	SuggestionSource   string   `json:"suggestionSource"`
	MissingWords       []string `json:"missingWords"`
	WrongWords         []string `json:"wrongWords"`
	LowConfidenceWords []string `json:"lowConfidenceWords"`
}

func (s *Service) evaluateRecite(ctx context.Context, p evalParams) (CheckResult, error) {
	if p.Emit != nil {
		if err := p.Emit(StreamEvent{Event: "progress", Stage: "align"}); err != nil {
			return CheckResult{}, err
		}
	}
	comp, err := CompareTexts(p.Target, p.ASR.Text, p.ASR.Confidence, p.ASR.LowConfidenceWords)
	if err != nil {
		return CheckResult{}, err
	}

	suggest := ruleSuggestion(comp)
	src := SuggestionRule
	// 严格仅当 85 <= accuracy < 95 时触发语义复核，且绝不覆盖确定性 Accuracy。
	if shouldReview(comp.Accuracy) && s.ai != nil {
		aiSug, aiSrc, ok := s.callReviewAI(ctx, p, comp)
		if ok {
			suggest = aiSug
			src = aiSrc
		}
	}
	lowAcc := comp.Accuracy < LowAccuracyThreshold
	return CheckResult{
		SessionID:          p.SessionID,
		ArticlePublicID:    p.ArticleID,
		ArticleTitle:       p.Title,
		TargetText:         p.Target,
		ASRText:            p.ASR.Text,
		NormalizedASRText:  comp.NormalizedASRText,
		ASRConfidence:      p.ASR.Confidence,
		Accuracy:           comp.Accuracy,
		MissingWords:       comp.MissingWords,
		WrongWords:         comp.WrongWords,
		LowConfidenceWords: comp.LowConfidenceWords,
		Suggestion:         trimRunes(suggest, MaxSuggestRunes),
		LowAccuracy:        lowAcc,
		ComparisonVersion:  comp.ComparisonVersion,
		SuggestionSource:   src,
		SuggestedActions:   suggestedActions(lowAcc),
		FinishedAt:         p.Now,
	}, nil
}

func (s *Service) callReviewAI(
	ctx context.Context,
	p evalParams,
	comp ComparisonResult,
) (string, SuggestionSource, bool) {
	compJSON, err := json.Marshal(comp)
	if err != nil {
		return "", SuggestionRule, false
	}
	recID := p.SessionID
	if recID == "" {
		recID = cognorautil.NewPublicID()
	}
	callCtx := ai.WithCallAuth(ctx, ai.CallAuth{UserID: p.ActorID, SpaceID: p.SpaceID})
	var finalJSON string
	err = s.ai.ReciteReview(callCtx, ai.ReciteReviewReq{
		RequestID:          cognorautil.NewPrefixedID("req"),
		ReciteRecordID:     recID,
		TargetText:         p.Target,
		ASRText:            p.ASR.Text,
		ASRConfidence:      p.ASR.Confidence,
		DeterministicScore: comp.Accuracy,
		ComparisonJSON:     string(compJSON),
	}, func(ev ai.FeatureEvent) error {
		switch ev.Event {
		case "progress", "delta":
			if p.Emit != nil {
				return p.Emit(StreamEvent{
					Event: ev.Event,
					Stage: ev.Stage,
					Field: ev.Field,
					Delta: ev.Delta,
				})
			}
		case "final":
			finalJSON = ev.ResultJSON
		}
		return nil
	})
	if err != nil || strings.TrimSpace(finalJSON) == "" {
		s.logger.Warn("recite ai review degraded to rule", slog.Any("err", err))
		return "", SuggestionRule, false
	}
	var w wireReview
	if err := json.Unmarshal([]byte(finalJSON), &w); err != nil {
		return "", SuggestionRule, false
	}
	sug := strings.TrimSpace(w.Suggestion)
	if sug == "" {
		return "", SuggestionRule, false
	}
	src := SuggestionSource(strings.ToUpper(strings.TrimSpace(w.SuggestionSource)))
	if src != SuggestionServerAI && src != SuggestionHybrid {
		src = SuggestionServerAI
	}
	return sug, src, true
}

func (s *Service) releaseFinish(ctx context.Context, actor, spaceID, sid string) {
	cleanCtx, cancel := cognorautil.DetachContext(ctx, 3*time.Second)
	defer cancel()
	if err := s.repo.ReleaseFinish(cleanCtx, actor, spaceID, sid); err != nil {
		s.logger.Warn("release recite finish failed",
			slog.String("sessionId", sid),
			slog.Any("err", err),
		)
	}
}

func trimRunes(v string, limit int) string {
	if utf8.RuneCountInString(v) <= limit {
		return v
	}
	return string([]rune(v)[:limit])
}
