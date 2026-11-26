package report

import (
	"context"
	"time"
)

type Repository interface {
	AggregateWeekly(ctx context.Context, actorUserID string, start, end time.Time) (WeeklyReport, error)
}

type Interpreter interface {
	Interpret(ctx context.Context, report WeeklyReport) (Interpretation, error)
}

type StreamingInterpreter interface {
	InterpretStream(
		ctx context.Context,
		report WeeklyReport,
		onDelta func(string) error,
	) (Interpretation, error)
}
