package ai

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/report"
)

var (
	_ report.Interpreter          = (*ReportInterpreter)(nil)
	_ report.StreamingInterpreter = (*ReportInterpreter)(nil)
)

// ReportInterpreter consumes the report Harness stream and returns its final schema.
type ReportInterpreter struct {
	client *Client
	ttl    time.Duration
}

// NewReportInterpreter creates an ai-service-backed weekly-report adapter.
func NewReportInterpreter(client *Client, ttl time.Duration) (*ReportInterpreter, error) {
	if client == nil {
		return nil, errors.New("AI client is required")
	}
	if ttl <= 0 {
		return nil, errors.New("run lease TTL must be positive")
	}
	return &ReportInterpreter{client: client, ttl: ttl}, nil
}

func (i *ReportInterpreter) Interpret(
	ctx context.Context,
	weekly report.WeeklyReport,
) (report.Interpretation, error) {
	return i.InterpretStream(ctx, weekly, nil)
}

func (i *ReportInterpreter) InterpretStream(
	ctx context.Context,
	weekly report.WeeklyReport,
	onDelta func(string) error,
) (report.Interpretation, error) {
	if strings.TrimSpace(weekly.SpaceID) == "" {
		return report.Interpretation{}, errors.New("weekly report is missing its space")
	}
	lease, err := NewRunLease(weekly.UserID, weekly.SpaceID, "", nil, i.ttl)
	if err != nil {
		return report.Interpretation{}, err
	}
	payload, err := json.Marshal(weekly)
	if err != nil {
		return report.Interpretation{}, fmt.Errorf("encode weekly report: %w", err)
	}
	stream, err := i.client.InterpretReport(ctx, InterpretReportRequest{
		ReportJSON: string(payload),
		Lease:      lease,
	})
	if err != nil {
		return report.Interpretation{}, err
	}
	for {
		event, recvErr := stream.Recv()
		if errors.Is(recvErr, io.EOF) {
			return report.Interpretation{}, errors.New("report stream ended without final output")
		}
		if recvErr != nil {
			return report.Interpretation{}, fmt.Errorf("receive report event: %w", recvErr)
		}
		switch event.GetEvent() {
		case "delta":
			if onDelta != nil && event.GetDelta() != "" {
				if err := onDelta(event.GetDelta()); err != nil {
					return report.Interpretation{}, err
				}
			}
		case "error", "cancelled":
			return report.Interpretation{}, fmt.Errorf(
				"%s: %s",
				event.GetErrorCode(),
				event.GetErrorMessage(),
			)
		case "final":
			var output struct {
				Text        string   `json:"text"`
				Suggestions []string `json:"suggestions"`
			}
			if err := json.Unmarshal([]byte(event.GetResultJson()), &output); err != nil {
				return report.Interpretation{}, fmt.Errorf("decode report result: %w", err)
			}
			if strings.TrimSpace(output.Text) == "" {
				return report.Interpretation{}, errors.New("report result is empty")
			}
			text := output.Text
			if len(output.Suggestions) > 0 {
				text += "\n\n建议：\n- " + strings.Join(output.Suggestions, "\n- ")
			}
			return report.Interpretation{Text: text, Source: "SERVER_AI"}, nil
		}
	}
}
