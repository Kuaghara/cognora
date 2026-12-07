package recite

import (
	"fmt"
	"strings"
	"unicode"

	"github.com/mozillazg/go-pinyin"
	"golang.org/x/text/width"
)

const MaxComparisonRunes = 5000

type alignmentOp uint8

const (
	opNone alignmentOp = iota
	opDelete
	opInsert
	opSubstitute
)

const (
	costExact                = 0
	costHomophone            = 25
	costLowConfidence        = 35
	costOverallLowConfidence = 60
	costEdit                 = 100
)

func normalizeTargetText(input string) string {
	return normalizeText(input, false)
}

func normalizeASRText(input string) string {
	return normalizeText(input, true)
}

func normalizeText(input string, removeFillers bool) string {
	text := strings.ToLower(width.Narrow.String(input))
	var builder strings.Builder
	builder.Grow(len(text))
	for _, r := range text {
		if unicode.IsSpace(r) || unicode.IsPunct(r) || unicode.IsSymbol(r) {
			continue
		}
		if !unicode.IsLetter(r) && !unicode.IsNumber(r) {
			continue
		}
		r = unicode.ToLower(r)
		if simplified, ok := commonSimplified[r]; ok {
			r = simplified
		}
		builder.WriteRune(r)
	}
	result := builder.String()
	if removeFillers {
		for _, filler := range []string{"嗯", "呃", "额", "唔", "啊", "那个", "就是说"} {
			result = strings.ReplaceAll(result, filler, "")
		}
	}
	return result
}

func compareTexts(
	targetText, asrText string,
	confidence float64,
	lowConfidenceWords []string,
) (ComparisonResult, error) {
	target := []rune(normalizeTargetText(targetText))
	asr := []rune(normalizeASRText(asrText))
	if len(target) == 0 || len(asr) == 0 {
		return ComparisonResult{}, ErrInvalidASRResult
	}
	if len(target) > MaxComparisonRunes || len(asr) > MaxComparisonRunes {
		return ComparisonResult{}, fmt.Errorf("%w: comparison text exceeds %d runes", ErrInvalidInput, MaxComparisonRunes)
	}

	lowWords := normalizeWordList(lowConfidenceWords, true)
	lowRunes := make(map[rune]struct{})
	for _, word := range lowWords {
		for _, r := range word {
			lowRunes[r] = struct{}{}
		}
	}

	rows := len(target) + 1
	cols := len(asr) + 1
	directions := make([]alignmentOp, rows*cols)
	previous := make([]int, cols)
	current := make([]int, cols)
	for j := 1; j < cols; j++ {
		previous[j] = j * costEdit
		directions[j] = opInsert
	}

	for i := 1; i < rows; i++ {
		current[0] = i * costEdit
		directions[i*cols] = opDelete
		for j := 1; j < cols; j++ {
			substitutionCost := substitutionUnitCost(target[i-1], asr[j-1], lowRunes, confidence)
			diagonal := previous[j-1] + substitutionCost
			deletion := previous[j] + costEdit
			insertion := current[j-1] + costEdit

			best := diagonal
			op := opSubstitute
			if deletion < best {
				best = deletion
				op = opDelete
			}
			if insertion < best {
				best = insertion
				op = opInsert
			}
			current[j] = best
			directions[i*cols+j] = op
		}
		previous, current = current, previous
	}

	totalCost := previous[len(asr)]
	editAccuracy := 100 * (1 - float64(totalCost)/(float64(len(target))*costEdit))
	if editAccuracy < 0 {
		editAccuracy = 0
	}
	lcsLen := lcsLength(target, asr)
	lcsAccuracy := 100 * float64(lcsLen) / float64(len(target))
	// Use pinyin-aware weighted edit distance as primary score, with LCS coverage
	// as a floor boost when heavy insertion noise would otherwise under-score.
	combined := editAccuracy
	if lcsAccuracy > combined && lcsLen > 0 {
		combined = editAccuracy*0.85 + lcsAccuracy*0.15
	}
	accuracy := roundAccuracy(combined)
	if accuracy < 0 {
		accuracy = 0
	}
	if accuracy > 100 {
		accuracy = 100
	}

	missing := make([]string, 0)
	wrong := make([]string, 0)
	missingRun := make([]rune, 0, 4)
	flushMissing := func() {
		if len(missingRun) == 0 {
			return
		}
		missing = append(missing, string(missingRun))
		missingRun = missingRun[:0]
	}

	i, j := len(target), len(asr)
	for i > 0 || j > 0 {
		op := directions[i*cols+j]
		switch op {
		case opSubstitute:
			flushMissing()
			if target[i-1] != asr[j-1] {
				wrong = append(wrong, fmt.Sprintf("%c→%c", target[i-1], asr[j-1]))
			}
			i--
			j--
		case opDelete:
			missingRun = append([]rune{target[i-1]}, missingRun...)
			i--
		case opInsert:
			flushMissing()
			extra := make([]rune, 0, 1)
			extra = append(extra, asr[j-1])
			for j > 1 && directions[i*cols+j-1] == opInsert {
				j--
				extra = append([]rune{asr[j-1]}, extra...)
			}
			wrong = append(wrong, "多余:"+string(extra))
			j--
		default:
			i = 0
			j = 0
		}
	}
	flushMissing()

	reverseStrings(missing)
	reverseStrings(wrong)
	missing = uniqueLimited(missing, 50)
	wrong = uniqueLimited(wrong, 50)
	lowWords = uniqueLimited(lowWords, 50)

	return ComparisonResult{
		Accuracy:           accuracy,
		MissingWords:       missing,
		WrongWords:         wrong,
		LowConfidenceWords: lowWords,
		NormalizedASRText:  string(asr),
		ComparisonVersion:  ComparisonVersion,
	}, nil
}

func substitutionUnitCost(
	target, actual rune,
	lowRunes map[rune]struct{},
	overallConfidence float64,
) int {
	if target == actual {
		return costExact
	}
	if areHomophonesOrNearPhonemes(target, actual) {
		return costHomophone
	}
	if _, low := lowRunes[actual]; low {
		return costLowConfidence
	}
	if overallConfidence < 0.5 {
		return costOverallLowConfidence
	}
	return costEdit
}

func lcsLength(a, b []rune) int {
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

var pinyinArgs = func() pinyin.Args {
	args := pinyin.NewArgs()
	args.Style = pinyin.Normal
	args.Heteronym = true
	return args
}()

func areHomophonesOrNearPhonemes(a, b rune) bool {
	if g := homophoneGroup(a); g != 0 && g == homophoneGroup(b) {
		return true
	}
	pa := pinyin.SinglePinyin(a, pinyinArgs)
	pb := pinyin.SinglePinyin(b, pinyinArgs)
	if len(pa) == 0 || len(pb) == 0 {
		return false
	}
	for _, sa := range pa {
		fa := normalizeFuzzyPinyin(sa)
		for _, sb := range pb {
			if sa == sb || fa == normalizeFuzzyPinyin(sb) {
				return true
			}
		}
	}
	return false
}

func normalizeFuzzyPinyin(syllable string) string {
	s := strings.ToLower(strings.TrimSpace(syllable))
	switch {
	case strings.HasPrefix(s, "zh"):
		s = "z" + s[2:]
	case strings.HasPrefix(s, "ch"):
		s = "c" + s[2:]
	case strings.HasPrefix(s, "sh"):
		s = "s" + s[2:]
	case strings.HasPrefix(s, "l") && len(s) > 1:
		s = "n" + s[1:]
	}
	switch {
	case strings.HasSuffix(s, "ing"):
		s = s[:len(s)-1]
	case strings.HasSuffix(s, "eng"):
		s = s[:len(s)-1]
	case strings.HasSuffix(s, "ang"):
		s = s[:len(s)-1]
	}
	return s
}

func shouldReview(accuracy float64) bool {
	return accuracy >= ReviewMinAccuracy && accuracy < ReviewMaxAccuracy
}

func deterministicSuggestion(result ComparisonResult) string {
	switch {
	case result.Accuracy < LowAccuracyThreshold:
		return fmt.Sprintf(
			"准确率偏低，建议先分段重读；当前漏读 %d 处、错读 %d 处，重点复习标记片段。",
			len(result.MissingWords),
			len(result.WrongWords),
		)
	case len(result.MissingWords) > 0 || len(result.WrongWords) > 0:
		return fmt.Sprintf(
			"整体较完整，建议重点复习漏读 %d 处、错读 %d 处。",
			len(result.MissingWords),
			len(result.WrongWords),
		)
	default:
		return "背诵完整，继续保持。"
	}
}

func normalizeWordList(values []string, removeFillers bool) []string {
	result := make([]string, 0, len(values))
	for _, value := range values {
		normalized := normalizeText(value, removeFillers)
		if normalized != "" {
			result = append(result, normalized)
		}
	}
	return uniqueLimited(result, 100)
}

func uniqueLimited(values []string, limit int) []string {
	seen := make(map[string]struct{}, len(values))
	result := make([]string, 0, len(values))
	for _, value := range values {
		value = strings.TrimSpace(value)
		if value == "" {
			continue
		}
		if _, exists := seen[value]; exists {
			continue
		}
		seen[value] = struct{}{}
		result = append(result, value)
		if len(result) == limit {
			break
		}
	}
	return result
}

func reverseStrings(values []string) {
	for left, right := 0, len(values)-1; left < right; left, right = left+1, right-1 {
		values[left], values[right] = values[right], values[left]
	}
}

func roundAccuracy(value float64) float64 {
	return float64(int64(value*100+0.5)) / 100
}

var commonSimplified = map[rune]rune{
	'國': '国', '學': '学', '習': '习', '書': '书', '讀': '读', '誦': '诵',
	'記': '记', '憶': '忆', '為': '为', '與': '与', '這': '这', '個': '个',
	'們': '们', '來': '来', '時': '时', '間': '间', '後': '后', '發': '发',
	'現': '现', '會': '会', '說': '说', '語': '语', '聽': '听', '寫': '写',
	'認': '认', '識': '识', '題': '题', '應': '应', '該': '该', '還': '还',
	'將': '将', '對': '对', '於': '于', '麼': '么', '沒': '没', '裡': '里',
	'並': '并', '從': '从', '過': '过', '開': '开', '關': '关', '門': '门',
	'問': '问', '實': '实', '際': '际', '義': '义', '無': '无', '數': '数',
	'據': '据', '點': '点', '總': '总', '結': '结', '論': '论', '體': '体',
	'專': '专', '業': '业', '動': '动', '機': '机', '樂': '乐',
}

var homophoneGroups = map[rune]int{
	'在': 1, '再': 1, '載': 1,
	'的': 2, '得': 2, '地': 2,
	'是': 3, '事': 3, '世': 3,
	'以': 4, '已': 4,
	'做': 5, '作': 5,
	'象': 6, '像': 6, '向': 6,
	'他': 7, '她': 7, '它': 7,
	'因': 8, '应': 8,
	'詞': 9, '词': 9, '辞': 9,
	'交': 10, '教': 10,
	'第': 2,
	'道': 11, '到': 11,
	'知': 12, '之': 12, '只': 12,
	'理': 13, '里': 13, '礼': 13,
	'其': 14, '期': 14, '齐': 14,
	'修': 15, '休': 15,
	'治': 16, '至': 16, '致': 16,
	'平': 17, '凭': 17, '评': 17,
}

func homophoneGroup(r rune) int {
	return homophoneGroups[r]
}
