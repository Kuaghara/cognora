package photo

import (
	"context"
	"errors"
	"fmt"
	"math"
	"regexp"
	"strconv"
	"strings"
)

var (
	arithPat = regexp.MustCompile(`^([+-]?(?:\d+(?:\.\d*)?|\.\d+))([+\-*/×÷xX])([+-]?(?:\d+(?:\.\d*)?|\.\d+))$`)
	numPat   = regexp.MustCompile(`^[+-]?(?:\d+(?:\.\d*)?|\.\d+)$`)
)

type arithOut struct {
	val      float64
	answer   string
	analysis string
}

// ruleSolve 仅对明确可解析的基础四则算式提供确定性规则兜底，不对复杂题做猜测。
func ruleSolve(qText string) (solvePayload, bool) {
	q := strings.TrimSpace(qText)
	out, ok := evalArith(q)
	if !ok {
		return solvePayload{}, false
	}
	return solvePayload{
		RawQuestionText:  q,
		QuestionText:     q,
		Answer:           out.answer,
		Analysis:         out.analysis,
		KnowledgeTags:    []string{"基础运算"},
		ResultSource:     SourceRule,
		CorrectionSource: CorrNone,
	}, true
}

// ruleJudge 在 AI 不可用时对基础四则算式的数字解答进行确定性规则判题。
func ruleJudge(qText, ansText string) (judgePayload, bool) {
	out, ok := evalArith(qText)
	if !ok {
		return judgePayload{}, false
	}
	ans, ok := parseNum(ansText)
	if !ok {
		return judgePayload{}, false
	}
	okAns := math.Abs(ans-out.val) <= 0.0001
	exp := fmt.Sprintf("本地规则校验通过：%s", out.analysis)
	score := 100
	errType := "NONE"
	if !okAns {
		exp = fmt.Sprintf("本地规则校验未通过：%s；你的答案为 %s", out.analysis, fmtNum(ans))
		score = 0
		errType = "CALCULATION"
	}
	return judgePayload{
		IsCorrect:     okAns,
		Score:         score,
		ErrorType:     errType,
		Explanation:   exp,
		Analysis:      out.analysis,
		KnowledgeTags: []string{"基础运算"},
		ResultSource:  SourceRule,
	}, true
}

func evalArith(qText string) (arithOut, bool) {
	expr, ok := normExpr(qText)
	if !ok {
		return arithOut{}, false
	}
	m := arithPat.FindStringSubmatch(expr)
	if len(m) != 4 {
		return arithOut{}, false
	}
	left, lErr := strconv.ParseFloat(m[1], 64)
	right, rErr := strconv.ParseFloat(m[3], 64)
	if lErr != nil || rErr != nil {
		return arithOut{}, false
	}
	op := m[2]
	var val float64
	switch op {
	case "+":
		val = left + right
	case "-":
		val = left - right
	case "*", "×", "x", "X":
		op = "*"
		val = left * right
	case "/", "÷":
		op = "/"
		if right == 0 {
			return arithOut{}, false
		}
		val = left / right
	default:
		return arithOut{}, false
	}
	if math.IsNaN(val) || math.IsInf(val, 0) {
		return arithOut{}, false
	}
	ans := fmtNum(val)
	return arithOut{
		val:      val,
		answer:   ans,
		analysis: fmt.Sprintf("本地规则识别到基础算式：%s %s %s = %s", fmtNum(left), op, fmtNum(right), ans),
	}, true
}

func normExpr(val string) (string, bool) {
	val = strings.TrimSpace(val)
	if val == "" {
		return "", false
	}
	val = strings.NewReplacer(
		"＋", "+", "－", "-", "−", "-", "／", "/",
		"（", "", "）", "", " ", "", "\t", "", "\r", "", "\n", "",
		"。", "", "，", "", ",", "",
	).Replace(val)
	for _, p := range []string{"请计算", "计算", "求解", "求", "解"} {
		if strings.HasPrefix(val, p) {
			val = strings.TrimSpace(strings.TrimPrefix(val, p))
			break
		}
	}
	for _, s := range []string{"的答案", "答案", "等于多少", "是多少", "=?", "=？", "?", "？", "="} {
		if strings.HasSuffix(val, s) {
			val = strings.TrimSpace(strings.TrimSuffix(val, s))
			break
		}
	}
	return val, val != ""
}

func parseNum(val string) (float64, bool) {
	val = strings.TrimSpace(val)
	if val == "" {
		return 0, false
	}
	val = strings.NewReplacer(
		"＋", "+", "－", "-", "−", "-", " ", "", "\t", "", "\r", "", "\n", "", "。", "", "，", "", ",", "",
	).Replace(val)
	for _, p := range []string{"最终答案是", "最终答案", "答案是", "答案", "答"} {
		if strings.HasPrefix(val, p) {
			val = strings.TrimSpace(strings.TrimPrefix(val, p))
			break
		}
	}
	if idx := strings.LastIndex(val, "="); idx >= 0 {
		val = strings.TrimSpace(val[idx+1:])
	}
	val = strings.Trim(val, "：:;；")
	if !numPat.MatchString(val) {
		return 0, false
	}
	num, err := strconv.ParseFloat(val, 64)
	if err != nil || math.IsNaN(num) || math.IsInf(num, 0) {
		return 0, false
	}
	return num, true
}

func fmtNum(val float64) string {
	if math.Abs(val) < 0.0000005 {
		val = 0
	}
	return strconv.FormatFloat(val, 'f', -1, 64)
}

func canRuleFallback(ctx context.Context, err error) bool {
	if err == nil || ctx.Err() != nil {
		return false
	}
	return !errors.Is(err, context.Canceled)
}
