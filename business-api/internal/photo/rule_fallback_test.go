package photo

import "testing"

func TestDeterministicRuleSolveSupportsBasicArithmetic(t *testing.T) {
	result, ok := deterministicRuleSolve("计算 12 × 3 = ?")
	if !ok {
		t.Fatal("deterministicRuleSolve() did not match")
	}
	if result.Answer != "36" || result.ResultSource != ResultSourceRule {
		t.Fatalf("result = %#v", result)
	}
}

func TestDeterministicRuleJudgeParsesCommonAnswerShapes(t *testing.T) {
	result, ok := deterministicRuleJudge("求 1+1", "1+1=2")
	if !ok {
		t.Fatal("deterministicRuleJudge() did not match")
	}
	if !result.IsCorrect || result.Score != 100 || result.ResultSource != ResultSourceRule {
		t.Fatalf("result = %#v", result)
	}
}

func TestDeterministicRuleRejectsUnsupportedQuestions(t *testing.T) {
	if _, ok := deterministicRuleSolve("证明勾股定理"); ok {
		t.Fatal("unsupported question unexpectedly matched")
	}
	if _, ok := deterministicRuleJudge("证明勾股定理", "2"); ok {
		t.Fatal("unsupported judge unexpectedly matched")
	}
}
