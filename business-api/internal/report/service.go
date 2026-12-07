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
	return s.WeeklyAt(ctx, actorUserID, time.Now().UTC().AddDate(0, 0, -6))
}

// WeeklyAt aggregates a seven-day window starting on the provided UTC day.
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
	return s.InterpretAt(ctx, actorUserID, time.Now().UTC().AddDate(0, 0, -6))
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

// InterpretStreamAt streams weekly-report deltas when the interpreter supports
// streaming, falling back to non-streaming interpretation or rule summary.
func (s *Service) InterpretStreamAt(
	ctx context.Context,
	actorUserID string,
	anchor time.Time,
	onDelta func(string) error,
) (Interpretation, error) {
	weekly, err := s.WeeklyAt(ctx, actorUserID, anchor)
	if err != nil {
		return Interpretation{}, err
	}
	var interpretation Interpretation
	if streamer, ok := s.interpreter.(StreamingInterpreter); ok {
		interpretation, err = streamer.InterpretStream(ctx, weekly, onDelta)
	} else {
		interpretation, err = s.interpreter.Interpret(ctx, weekly)
		if err == nil && onDelta != nil && strings.TrimSpace(interpretation.Text) != "" {
			if deltaErr := onDelta(interpretation.Text); deltaErr != nil {
				return Interpretation{}, deltaErr
			}
		}
	}
	if err != nil {
		fallback := Interpretation{Text: ruleFallback(weekly), Source: "RULE"}
		return fallback, fmt.Errorf("%w: %v", ErrInterpreterUnavailable, err)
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
		return "最近 7 天暂无学习记录，完成拍照解题或背诵检查后即可生成详细解读。"
	}
	return fmt.Sprintf(
		"最近 7 天共完成 %d 道题（答对 %d 道），完成 %d 次背诵检查（平均准确度 %.1f%%）。AI 深度解读服务暂不可用，当前展示基础统计摘要。",
		report.ProblemCount,
		report.CorrectCount,
		report.ReciteCount,
		report.AverageAccuracy,
	)
}
