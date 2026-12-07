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
	simpleArithmeticPattern = regexp.MustCompile(`^([+-]?(?:\d+(?:\.\d*)?|\.\d+))([+\-*/×÷xX])([+-]?(?:\d+(?:\.\d*)?|\.\d+))$`)
	simpleNumberPattern     = regexp.MustCompile(`^[+-]?(?:\d+(?:\.\d*)?|\.\d+)$`)
)

// deterministicRuleSolve is intentionally narrow. It only answers a fully
// parsed basic arithmetic expression and never guesses an answer for other
// question types.
func deterministicRuleSolve(questionText string) (SolveAIResult, bool) {
	question := strings.TrimSpace(questionText)
	solution, ok := evaluateSimpleArithmetic(question)
	if !ok {
		return SolveAIResult{}, false
	}
	return SolveAIResult{
		RawQuestionText:  question,
		QuestionText:     question,
		Answer:           solution.answer,
		Analysis:         solution.analysis,
		KnowledgeTags:    []string{"基础运算"},
		ResultSource:     ResultSourceRule,
		CorrectionSource: CorrectionSourceNone,
	}, true
}

// deterministicRuleJudge compares a parsed numeric answer with a basic
// arithmetic question. It is the safe server-side fallback when ai-service is
// unavailable and the question type can be evaluated without a model.
func deterministicRuleJudge(questionText, answerText string) (JudgeAIResult, bool) {
	solution, ok := evaluateSimpleArithmetic(questionText)
	if !ok {
		return JudgeAIResult{}, false
	}
	answer, ok := parseRuleNumber(answerText)
	if !ok {
		return JudgeAIResult{}, false
	}
	correct := math.Abs(answer-solution.value) <= 0.0001
	explanation := fmt.Sprintf("本地规则校验通过：%s", solution.analysis)
	score := 100
	errorType := "NONE"
	if !correct {
		explanation = fmt.Sprintf(
			"本地规则校验未通过：%s；你的答案为 %s",
			solution.analysis,
			formatRuleNumber(answer),
		)
		score = 0
		errorType = "CALCULATION"
	}
	return JudgeAIResult{
		IsCorrect:     correct,
		Score:         score,
		ErrorType:     errorType,
		Explanation:   explanation,
		Analysis:      solution.analysis,
		KnowledgeTags: []string{"基础运算"},
		ResultSource:  ResultSourceRule,
	}, true
}

type ruleArithmeticSolution struct {
	value    float64
	answer   string
	analysis string
}

func evaluateSimpleArithmetic(questionText string) (ruleArithmeticSolution, bool) {
	expression, ok := normalizeRuleExpression(questionText)
	if !ok {
		return ruleArithmeticSolution{}, false
	}
	match := simpleArithmeticPattern.FindStringSubmatch(expression)
	if len(match) != 4 {
		return ruleArithmeticSolution{}, false
	}
	left, leftErr := strconv.ParseFloat(match[1], 64)
	right, rightErr := strconv.ParseFloat(match[3], 64)
	if leftErr != nil || rightErr != nil {
		return ruleArithmeticSolution{}, false
	}
	operator := match[2]
	var value float64
	switch operator {
	case "+":
		value = left + right
	case "-":
		value = left - right
	case "*", "×", "x", "X":
		operator = "*"
		value = left * right
	case "/", "÷":
		operator = "/"
		if right == 0 {
			return ruleArithmeticSolution{}, false
		}
		value = left / right
	default:
		return ruleArithmeticSolution{}, false
	}
	if math.IsNaN(value) || math.IsInf(value, 0) {
		return ruleArithmeticSolution{}, false
	}
	leftText := formatRuleNumber(left)
	rightText := formatRuleNumber(right)
	answer := formatRuleNumber(value)
	return ruleArithmeticSolution{
		value:    value,
		answer:   answer,
		analysis: fmt.Sprintf("本地规则识别到基础算式：%s %s %s = %s", leftText, operator, rightText, answer),
	}, true
}

func normalizeRuleExpression(value string) (string, bool) {
	value = strings.TrimSpace(value)
	if value == "" {
		return "", false
	}
	value = strings.NewReplacer(
		"＋", "+",
		"－", "-",
		"−", "-",
		"／", "/",
		"（", "",
		"）", "",
		" ", "",
		"\t", "",
		"\r", "",
		"\n", "",
		"。", "",
		"，", "",
		",", "",
	).Replace(value)
	for _, prefix := range []string{"请计算", "计算", "求解", "求", "解"} {
		if strings.HasPrefix(value, prefix) {
			value = strings.TrimSpace(strings.TrimPrefix(value, prefix))
			break
		}
	}
	for _, suffix := range []string{"的答案", "答案", "等于多少", "是多少", "=?", "=？", "?", "？", "="} {
		if strings.HasSuffix(value, suffix) {
			value = strings.TrimSpace(strings.TrimSuffix(value, suffix))
			break
		}
	}
	if value == "" {
		return "", false
	}
	return value, true
}

func parseRuleNumber(value string) (float64, bool) {
	value = strings.TrimSpace(value)
	if value == "" {
		return 0, false
	}
	value = strings.NewReplacer(
		"＋", "+",
		"－", "-",
		"−", "-",
		" ", "",
		"\t", "",
		"\r", "",
		"\n", "",
		"。", "",
		"，", "",
		",", "",
	).Replace(value)
	for _, prefix := range []string{"最终答案是", "最终答案", "答案是", "答案", "答"} {
		if strings.HasPrefix(value, prefix) {
			value = strings.TrimSpace(strings.TrimPrefix(value, prefix))
			break
		}
	}
	if index := strings.LastIndex(value, "="); index >= 0 {
		value = strings.TrimSpace(value[index+1:])
	}
	value = strings.Trim(value, "：:;；")
	if !simpleNumberPattern.MatchString(value) {
		return 0, false
	}
	number, err := strconv.ParseFloat(value, 64)
	if err != nil || math.IsNaN(number) || math.IsInf(number, 0) {
		return 0, false
	}
	return number, true
}

func formatRuleNumber(value float64) string {
	if math.Abs(value) < 0.0000005 {
		value = 0
	}
	return strconv.FormatFloat(value, 'f', -1, 64)
}

func isRuleFallbackAllowed(ctx context.Context, processorErr error) bool {
	if processorErr == nil || ctx.Err() != nil {
		return false
	}
	return !errors.Is(processorErr, context.Canceled)
}
