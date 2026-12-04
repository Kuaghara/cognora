package recite

import (
	"errors"
	"strings"
	"testing"
)

func TestNormalizeWidthScriptAndFillers(t *testing.T) {
	if got := NormalizeASR("嗯，國學 ＡＢＣ！那个"); got != "国学abc" {
		t.Fatalf("NormalizeASR() = %q, want %q", got, "国学abc")
	}
	if got := NormalizeTarget("國學，ＡＢＣ。"); got != "国学abc" {
		t.Fatalf("NormalizeTarget() = %q, want %q", got, "国学abc")
	}
}

func TestCompareTextsHomophonesAndNearPhonemes(t *testing.T) {
	cases := []struct {
		name        string
		target      string
		asr         string
		conf        float64
		lowWords    []string
		wantAcc     float64
		wantMissing []string
	}{
		{
			name:        "忽略标点并记录漏读",
			target:      "甲乙丙丁。",
			asr:         "甲，乙！",
			conf:        0.9,
			wantAcc:     50,
			wantMissing: []string{"丙丁"},
		},
		{
			name:    "同音字轻罚（在/再）",
			target:  "在此",
			asr:     "再此",
			conf:    0.9,
			wantAcc: 87.5,
		},
		{
			name:    "全量拼音表同音字匹配（地/弟）",
			target:  "天地玄黄",
			asr:     "天弟玄黄",
			conf:    0.9,
			wantAcc: 93.75,
		},
		{
			name:    "模糊音平翘舌与前后鼻音轻罚（诗/私）",
			target:  "唐诗宋词",
			asr:     "唐私宋词",
			conf:    0.9,
			wantAcc: 93.75,
		},
		{
			name:     "低置信度词降权惩罚",
			target:   "天地玄黄",
			asr:      "天木玄黄",
			conf:     0.5,
			lowWords: []string{"木"},
			wantAcc:  91.25,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			res, err := CompareTexts(tc.target, tc.asr, tc.conf, tc.lowWords)
			if err != nil {
				t.Fatalf("CompareTexts() err = %v", err)
			}
			if res.Accuracy != tc.wantAcc {
				t.Fatalf("accuracy = %v, want %v (res=%+v)", res.Accuracy, tc.wantAcc, res)
			}
			if len(tc.wantMissing) > 0 {
				if len(res.MissingWords) != len(tc.wantMissing) || res.MissingWords[0] != tc.wantMissing[0] {
					t.Fatalf("missing = %#v, want %#v", res.MissingWords, tc.wantMissing)
				}
			}
		})
	}
}

func TestCompareTextsRejectsOversized(t *testing.T) {
	big := strings.Repeat("甲", MaxComparisonRunes+1)
	_, err := CompareTexts(big, big, 1, nil)
	if !errors.Is(err, ErrInvalidInput) {
		t.Fatalf("err = %v, want ErrInvalidInput", err)
	}
}

func TestReviewBandBoundaries(t *testing.T) {
	if shouldReview(84.99) || !shouldReview(85.0) || !shouldReview(94.99) || shouldReview(95.0) {
		t.Fatal("review window must strictly be [85, 95)")
	}
}
