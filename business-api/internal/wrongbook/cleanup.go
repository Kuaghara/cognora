package wrongbook

import (
	"context"
	"log/slog"
	"strings"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// CleanupOCR 调用 ai.CorrectText 执行 F07 OCR 题干纠错：
// confidence >= 0.90 且仅含 TYPO/PUNCTUATION/FORMAT 时自动落库，否则返回差异交由用户确认。
func (s *Service) CleanupOCR(ctx context.Context, actorID string, in CleanupIn) (CleanupResult, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return CleanupResult{}, err
	}
	if s.ai == nil {
		return CleanupResult{}, ErrAIUnavailable
	}
	raw := strings.TrimSpace(in.RawText)
	srcID := strings.TrimSpace(in.SourceRecordID)
	kind := TextKind(strings.ToUpper(strings.TrimSpace(string(in.TextKind))))
	if raw == "" || srcID == "" || !kind.Valid() ||
		utf8.RuneCountInString(raw) > MaxCleanupRunes ||
		utf8.RuneCountInString(srcID) > MaxTagRunes {
		return CleanupResult{}, ErrInvalidInput
	}
	reqID := strings.TrimSpace(in.RequestID)
	if reqID == "" {
		reqID = cognorautil.NewPrefixedID("req")
	}
	callCtx := ai.WithCallAuth(ctx, ai.CallAuth{UserID: actor, SpaceID: spaceID})
	resp, err := s.ai.CorrectText(callCtx, ai.CorrectTextReq{
		RequestID:      reqID,
		RawText:        raw,
		SourceRecordID: srcID,
		TextKind:       string(kind),
	})
	if err != nil {
		return CleanupResult{}, err
	}

	corrs, allAllowed := mapCorrections(resp.Corrections)
	corrected := strings.TrimSpace(resp.CorrectedText)
	if corrected == "" {
		corrected = raw
	}
	autoApply := resp.Confidence >= AutoApplyConf &&
		!resp.NeedsConfirmation &&
		len(corrs) > 0 &&
		allAllowed &&
		corrected != raw
	if autoApply {
		if _, err := s.repo.CorrectBySource(ctx, actor, spaceID, srcID, corrected); err != nil {
			s.logger.Warn("auto apply ocr cleanup failed", slog.Any("err", err))
			autoApply = false
		}
	}
	return CleanupResult{
		RawText:           raw,
		CorrectedText:     corrected,
		Corrections:       corrs,
		Confidence:        resp.Confidence,
		Source:            "SERVER_HARNESS",
		CorrectionSource:  "SERVER_HARNESS",
		NeedsConfirmation: !autoApply && corrected != raw,
		AutoApplied:       autoApply,
	}, nil
}

// ConfirmCleanup 在用户确认低置信度 OCR 纠错差异后，将最终题干写回错题本。
func (s *Service) ConfirmCleanup(
	ctx context.Context,
	actorID string,
	in ConfirmCleanupIn,
) (bool, error) {
	actor, spaceID, err := s.resolveScope(ctx, actorID)
	if err != nil {
		return false, err
	}
	srcID := strings.TrimSpace(in.SourceRecordID)
	text := strings.TrimSpace(in.CorrectedText)
	if srcID == "" || text == "" ||
		utf8.RuneCountInString(srcID) > MaxTagRunes ||
		utf8.RuneCountInString(text) > MaxTextRunes {
		return false, ErrInvalidInput
	}
	return s.repo.CorrectBySource(ctx, actor, spaceID, srcID, text)
}

func mapCorrections(raw []ai.TextCorrection) ([]TextCorrection, bool) {
	out := make([]TextCorrection, 0, len(raw))
	allAllowed := true
	for _, it := range raw {
		typ := normCorrType(it.Type)
		if !CorrType(typ).Valid() {
			allAllowed = false
		}
		out = append(out, TextCorrection{From: it.From, To: it.To, Type: typ})
	}
	return out, allAllowed
}

func normCorrType(raw string) string {
	v := strings.ToUpper(strings.TrimSpace(raw))
	return strings.TrimPrefix(v, "CORRECTION_TYPE_")
}
