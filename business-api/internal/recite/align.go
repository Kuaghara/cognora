package recite

import (
	"fmt"
	"strings"
	"unicode"
)

type alignOp uint8

const (
	opNone alignOp = iota
	opDelete
	opInsert
	opSubstitute
)

const (
	costExact       = 0
	costHomophone   = 25
	costLowConf     = 35
	costOverallLow  = 60
	costEdit        = 100
	maxDiffItems    = 50
	maxLowConfItems = 100
)

// NormalizeTarget 规范化背诵目标原文（全半角、大小写、繁简与标点清理，不删语气词）。
func NormalizeTarget(input string) string {
	return normText(input, false)
}

// NormalizeASR 规范化语音识别文本（额外剥离口语填充语气词）。
func NormalizeASR(input string) string {
	return normText(input, true)
}

func normText(input string, dropFillers bool) string {
	var b strings.Builder
	b.Grow(len(input))
	for _, r := range input {
		r = narrowRune(r)
		if unicode.IsSpace(r) || unicode.IsPunct(r) || unicode.IsSymbol(r) {
			continue
		}
		if !unicode.IsLetter(r) && !unicode.IsNumber(r) {
			continue
		}
		r = unicode.ToLower(r)
		if simp, ok := commonSimplified[r]; ok {
			r = simp
		}
		b.WriteRune(r)
	}
	res := b.String()
	if dropFillers {
		for _, f := range []string{"嗯", "呃", "额", "唔", "啊", "那个", "就是说"} {
			res = strings.ReplaceAll(res, f, "")
		}
	}
	return res
}

// CompareTexts 执行拼音/音素感知加权序列对齐（LCS 仅作辅助下界补偿）并计算确定性准确率。
func CompareTexts(
	targetText, asrText string,
	conf float64,
	lowConfWords []string,
) (ComparisonResult, error) {
	target := []rune(NormalizeTarget(targetText))
	asr := []rune(NormalizeASR(asrText))
	if len(target) == 0 || len(asr) == 0 {
		return ComparisonResult{}, ErrInvalidASR
	}
	if len(target) > MaxComparisonRunes || len(asr) > MaxComparisonRunes {
		return ComparisonResult{}, ErrInvalidInput.WithMessage(
			fmt.Sprintf("比对文本长度不能超过 %d 个字符", MaxComparisonRunes),
		)
	}

	lowWords := normWordList(lowConfWords, true)
	lowRunes := make(map[rune]struct{}, len(lowWords)*2)
	for _, w := range lowWords {
		for _, r := range w {
			lowRunes[r] = struct{}{}
		}
	}

	totalCost, dirs, cols := runAlignDP(target, asr, lowRunes, conf)
	acc := computeAcc(target, asr, totalCost)
	missing, wrong := backtrackDiff(target, asr, dirs, cols)
	return ComparisonResult{
		Accuracy:           acc,
		MissingWords:       uniqueLimit(missing, maxDiffItems),
		WrongWords:         uniqueLimit(wrong, maxDiffItems),
		LowConfidenceWords: uniqueLimit(lowWords, maxDiffItems),
		NormalizedASRText:  string(asr),
		ComparisonVersion:  ComparisonVersion,
	}, nil
}

func runAlignDP(
	target, asr []rune,
	lowRunes map[rune]struct{},
	conf float64,
) (int, []alignOp, int) {
	rows := len(target) + 1
	cols := len(asr) + 1
	dirs := make([]alignOp, rows*cols)
	prev := make([]int, cols)
	curr := make([]int, cols)
	for j := 1; j < cols; j++ {
		prev[j] = j * costEdit
		dirs[j] = opInsert
	}
	for i := 1; i < rows; i++ {
		curr[0] = i * costEdit
		dirs[i*cols] = opDelete
		for j := 1; j < cols; j++ {
			sub := subCost(target[i-1], asr[j-1], lowRunes, conf)
			diag := prev[j-1] + sub
			del := prev[j] + costEdit
			ins := curr[j-1] + costEdit

			best := diag
			op := opSubstitute
			if del < best {
				best = del
				op = opDelete
			}
			if ins < best {
				best = ins
				op = opInsert
			}
			curr[j] = best
			dirs[i*cols+j] = op
		}
		prev, curr = curr, prev
	}
	return prev[len(asr)], dirs, cols
}

func computeAcc(target, asr []rune, totalCost int) float64 {
	editAcc := 100 * (1 - float64(totalCost)/(float64(len(target))*costEdit))
	if editAcc < 0 {
		editAcc = 0
	}
	lcs := lcsLen(target, asr)
	lcsAcc := 100 * float64(lcs) / float64(len(target))
	// 主分数采用拼音加权编辑距离；插入噪声过多时以 15% LCS 覆盖率做温和补偿。
	combined := editAcc
	if lcsAcc > combined && lcs > 0 {
		combined = editAcc*0.85 + lcsAcc*0.15
	}
	acc := roundAcc(combined)
	if acc < 0 {
		return 0
	}
	if acc > 100 {
		return 100
	}
	return acc
}

func backtrackDiff(target, asr []rune, dirs []alignOp, cols int) ([]string, []string) {
	missing := make([]string, 0)
	wrong := make([]string, 0)
	missRun := make([]rune, 0, 4)
	flush := func() {
		if len(missRun) == 0 {
			return
		}
		missing = append(missing, string(missRun))
		missRun = missRun[:0]
	}

	i, j := len(target), len(asr)
	for i > 0 || j > 0 {
		switch dirs[i*cols+j] {
		case opSubstitute:
			flush()
			if target[i-1] != asr[j-1] {
				wrong = append(wrong, fmt.Sprintf("%c→%c", target[i-1], asr[j-1]))
			}
			i--
			j--
		case opDelete:
			missRun = append([]rune{target[i-1]}, missRun...)
			i--
		case opInsert:
			flush()
			extra := []rune{asr[j-1]}
			for j > 1 && dirs[i*cols+j-1] == opInsert {
				j--
				extra = append([]rune{asr[j-1]}, extra...)
			}
			wrong = append(wrong, "多余:"+string(extra))
			j--
		default:
			i, j = 0, 0
		}
	}
	flush()
	reverseSlice(missing)
	reverseSlice(wrong)
	return missing, wrong
}

func subCost(target, actual rune, lowRunes map[rune]struct{}, conf float64) int {
	if target == actual {
		return costExact
	}
	if nearPhoneme(target, actual) {
		return costHomophone
	}
	if _, low := lowRunes[actual]; low {
		return costLowConf
	}
	if conf < 0.5 {
		return costOverallLow
	}
	return costEdit
}

func lcsLen(a, b []rune) int {
	if len(a) == 0 || len(b) == 0 {
		return 0
	}
	prev := make([]int, len(b)+1)
	curr := make([]int, len(b)+1)
	for i := 1; i <= len(a); i++ {
		for j := 1; j <= len(b); j++ {
			if a[i-1] == b[j-1] {
				curr[j] = prev[j-1] + 1
			} else if prev[j] >= curr[j-1] {
				curr[j] = prev[j]
			} else {
				curr[j] = curr[j-1]
			}
		}
		prev, curr = curr, prev
	}
	return prev[len(b)]
}

func shouldReview(acc float64) bool {
	return acc >= ReviewMinAccuracy && acc < ReviewMaxAccuracy
}

func ruleSuggestion(res ComparisonResult) string {
	switch {
	case res.Accuracy < LowAccuracyThreshold:
		return fmt.Sprintf(
			"准确率偏低，建议先分段重读；当前漏读 %d 处、错读 %d 处，重点复习标记片段。",
			len(res.MissingWords), len(res.WrongWords),
		)
	case len(res.MissingWords) > 0 || len(res.WrongWords) > 0:
		return fmt.Sprintf(
			"整体较完整，建议重点复习漏读 %d 处、错读 %d 处。",
			len(res.MissingWords), len(res.WrongWords),
		)
	default:
		return "背诵完整，继续保持。"
	}
}

func suggestedActions(lowAcc bool) []SuggestedAction {
	if !lowAcc {
		return []SuggestedAction{}
	}
	return []SuggestedAction{
		{Type: "ADD_TO_WRONGBOOK", Label: "加入错题本"},
		{Type: "GENERATE_RECOMMENDATION", Label: "生成推荐"},
	}
}

func normWordList(vals []string, dropFillers bool) []string {
	out := make([]string, 0, len(vals))
	for _, v := range vals {
		if n := normText(v, dropFillers); n != "" {
			out = append(out, n)
		}
	}
	return uniqueLimit(out, maxLowConfItems)
}

func uniqueLimit(vals []string, limit int) []string {
	seen := make(map[string]struct{}, len(vals))
	out := make([]string, 0, len(vals))
	for _, v := range vals {
		v = strings.TrimSpace(v)
		if v == "" {
			continue
		}
		if _, ok := seen[v]; ok {
			continue
		}
		seen[v] = struct{}{}
		out = append(out, v)
		if len(out) == limit {
			break
		}
	}
	return out
}

func reverseSlice(vals []string) {
	for l, r := 0, len(vals)-1; l < r; l, r = l+1, r-1 {
		vals[l], vals[r] = vals[r], vals[l]
	}
}

func roundAcc(v float64) float64 {
	return float64(int64(v*100+0.5)) / 100
}
