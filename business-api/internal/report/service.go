package report

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"
)

type Service struct {
	repository  Repository
	interpreter Interpreter
}

func NewService(repository Repository, interpreter Interpreter) (*Service, error) {
	if repository == nil {
		return nil, errors.New("report repository is required")
	}
	if interpreter == nil {
		return nil, errors.New("report interpreter is required")
	}
	return &Service{repository: repository, interpreter: interpreter}, nil
}

func (s *Service) Weekly(ctx context.Context, actorUserID string) (WeeklyReport, error) {
	return s.WeeklyAt(ctx, actorUserID, time.Now().UTC())
}

// WeeklyAt aggregates a seven-day window anchored at the provided UTC day.
func (s *Service) WeeklyAt(
	ctx context.Context,
	actorUserID string,
	anchor time.Time,
) (WeeklyReport, error) {
	actor := strings.TrimSpace(actorUserID)
	if actor == "" {
		return WeeklyReport{}, ErrInvalidActor
	}
	anchor = anchor.UTC()
	start := time.Date(anchor.Year(), anchor.Month(), anchor.Day(), 0, 0, 0, 0, time.UTC)
	end := start.AddDate(0, 0, 6)
	end = time.Date(end.Year(), end.Month(), end.Day(), 23, 59, 59, 999999999, time.UTC)
	return s.repository.AggregateWeekly(ctx, actor, start, end)
}

func (s *Service) Interpret(ctx context.Context, actorUserID string) (Interpretation, error) {
	return s.InterpretAt(ctx, actorUserID, time.Now().UTC())
}

// InterpretAt interprets the report anchored at the supplied UTC day.
func (s *Service) InterpretAt(
	ctx context.Context,
	actorUserID string,
	anchor time.Time,
) (Interpretation, error) {
	weekly, err := s.WeeklyAt(ctx, actorUserID, anchor)
	if err != nil {
		return Interpretation{}, err
	}
	interpretation, err := s.interpreter.Interpret(ctx, weekly)
	if err != nil {
		return Interpretation{Text: ruleFallback(weekly), Source: "RULE"}, fmt.Errorf("%w: %v", ErrInterpreterUnavailable, err)
	}
	if strings.TrimSpace(interpretation.Text) == "" {
		return Interpretation{}, errors.New("report interpreter returned empty text")
	}
	if interpretation.Source == "" {
		interpretation.Source = "SERVER_AI"
	}
	return interpretation, nil
}

func ruleFallback(report WeeklyReport) string {
	if report.ReciteCount == 0 && report.ProblemCount == 0 {
		return "No study records in the last 7 days."
	}
	return fmt.Sprintf("Last 7 days: %d problems, %d correct, %d recite checks.", report.ProblemCount, report.CorrectCount, report.ReciteCount)
}
