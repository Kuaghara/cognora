package recite

import (
	"errors"
	"strings"
	"testing"
)

func TestNormalizeTextRemovesNoiseAndNormalizesWidthAndScript(t *testing.T) {
	if got := normalizeASRText("嗯，國學 ＡＢＣ！那个"); got != "国学abc" {
		t.Fatalf("normalizeASRText() = %q", got)
	}
	if got := normalizeTargetText("國學，ＡＢＣ。"); got != "国学abc" {
		t.Fatalf("normalizeTargetText() = %q", got)
	}
}

func TestCompareTextsIgnoresPunctuationAndTracksMissingWords(t *testing.T) {
	result, err := compareTexts("甲乙丙丁。", "甲，乙！", 0.9, nil)
	if err != nil {
		t.Fatal(err)
	}
	if result.Accuracy != 50 {
		t.Fatalf("accuracy = %v, want 50", result.Accuracy)
	}
	if len(result.MissingWords) != 1 || result.MissingWords[0] != "丙丁" {
		t.Fatalf("missing = %#v", result.MissingWords)
	}
}

func TestCompareTextsPenalizesHomophonesAndLowConfidenceLess(t *testing.T) {
	homophone, err := compareTexts("在此", "再此", 0.9, nil)
	if err != nil {
		t.Fatal(err)
	}
	if homophone.Accuracy != 87.5 {
		t.Fatalf("homophone accuracy = %v, want 87.5", homophone.Accuracy)
	}

	lowConfidence, err := compareTexts("天地玄黄", "天弟玄黄", 0.5, []string{"弟"})
	if err != nil {
		t.Fatal(err)
	}
	if lowConfidence.Accuracy != 91.25 {
		t.Fatalf("low-confidence accuracy = %v, want 91.25", lowConfidence.Accuracy)
	}
	if len(lowConfidence.WrongWords) != 1 || len(lowConfidence.LowConfidenceWords) != 1 {
		t.Fatalf("comparison = %#v", lowConfidence)
	}
}

func TestCompareTextsRejectsOversizedComparison(t *testing.T) {
	oversized := strings.Repeat("甲", MaxComparisonRunes+1)
	_, err := compareTexts(oversized, oversized, 1, nil)
	if !errors.Is(err, ErrInvalidInput) {
		t.Fatalf("error = %v, want ErrInvalidInput", err)
	}
}

func TestReviewWindowBoundaries(t *testing.T) {
	if shouldReview(84.99) || !shouldReview(85) || !shouldReview(94.99) || shouldReview(95) {
		t.Fatal("review window must be [85, 95)")
	}
}
