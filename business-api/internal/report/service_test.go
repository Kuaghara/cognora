package report

import (
	"context"
	"errors"
	"testing"
	"time"
)

type fakeRepository struct {
	report WeeklyReport
	err    error
}

func (r fakeRepository) AggregateWeekly(context.Context, string, time.Time, time.Time) (WeeklyReport, error) {
	return r.report, r.err
}

type fakeInterpreter struct {
	result Interpretation
	err    error
}

func (i fakeInterpreter) Interpret(context.Context, WeeklyReport) (Interpretation, error) {
	return i.result, i.err
}

func TestWeeklyRequiresActor(t *testing.T) {
	service, _ := NewService(fakeRepository{}, fakeInterpreter{})
	if _, err := service.Weekly(context.Background(), " "); !errors.Is(err, ErrInvalidActor) {
		t.Fatalf("expected actor error, got %v", err)
	}
}

func TestInterpretFallsBackWhenAIUnavailable(t *testing.T) {
	service, _ := NewService(fakeRepository{report: WeeklyReport{ProblemCount: 3, CorrectCount: 2, ReciteCount: 1}}, fakeInterpreter{err: errors.New("boom")})
	result, err := service.Interpret(context.Background(), "user")
	if !errors.Is(err, ErrInterpreterUnavailable) {
		t.Fatalf("expected interpreter unavailable, got %v", err)
	}
	if result.Source != "RULE" || result.Text == "" {
		t.Fatalf("unexpected fallback: %+v", result)
	}
}

func TestInterpretUsesAI(t *testing.T) {
	service, _ := NewService(fakeRepository{}, fakeInterpreter{result: Interpretation{Text: "summary"}})
	result, err := service.Interpret(context.Background(), "user")
	if err != nil {
		t.Fatal(err)
	}
	if result.Source != "SERVER_AI" || result.Text != "summary" {
		t.Fatalf("unexpected result: %+v", result)
	}
}
