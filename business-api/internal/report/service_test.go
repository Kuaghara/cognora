package report_test

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/report"
	"github.com/Kuaghara/cognora/business-api/internal/report/reportfake"
)

type failingAI struct {
	err error
}

func (f failingAI) InterpretReport(context.Context, string, string, func(ai.HarnessEvent) error) error {
	return f.err
}

func (f failingAI) QuickReaderChat(context.Context, ai.QuickReaderReq, func(ai.HarnessEvent) error) error {
	return f.err
}

func newTestService(
	t *testing.T,
	clk cognorautil.Clock,
	streamer report.AIStreamer,
) (*report.Service, *reportfake.Store) {
	t.Helper()
	store := reportfake.New()
	svc, err := report.NewService(report.Deps{
		Repo:   store,
		Spaces: store,
		AI:     streamer,
		Clock:  clk,
	})
	if err != nil {
		t.Fatalf("NewService failed: %v", err)
	}
	return svc, store
}

func TestWeeklyCSTWindowAndZeroReport(t *testing.T) {
	// 2026-12-04 17:30:00 UTC 对应 CST 2026-12-05 01:30:00，验证按 CST 自然日切窗（11-29..12-05）。
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 17, 30, 0, 0, time.UTC)}
	svc, store := newTestService(t, clk, nil)
	store.SetActiveSpace("user-1", "space-1")

	rep, err := svc.Weekly(context.Background(), "user-1")
	if err != nil {
		t.Fatalf("Weekly failed: %v", err)
	}
	if rep.WeekStartDate != "2026-11-29" || rep.WeekEndDate != "2026-12-05" {
		t.Fatalf("CST window = %s..%s, want 2026-11-29..2026-12-05", rep.WeekStartDate, rep.WeekEndDate)
	}
	if len(rep.Daily) != 7 {
		t.Fatalf("len(daily) = %d, want 7", len(rep.Daily))
	}
	if rep.Daily[0].Date != "2026-11-29" || rep.Daily[6].Date != "2026-12-05" {
		t.Fatalf("daily edges = %s..%s", rep.Daily[0].Date, rep.Daily[6].Date)
	}
	if store.LastWindow.StartUTC.Format(time.RFC3339) != "2026-11-28T16:00:00Z" ||
		store.LastWindow.EndUTC.Format(time.RFC3339) != "2026-12-05T16:00:00Z" {
		t.Fatalf("UTC bounds = %s..%s", store.LastWindow.StartUTC, store.LastWindow.EndUTC)
	}
}

func TestWeeklyPermissionsAndCrossSpace(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 4, 0, 0, 0, time.UTC)}
	svc, store := newTestService(t, clk, nil)
	store.SetActiveSpace("user-1", "space-1")
	store.SetReport("user-1", "space-1", report.WeeklyReport{
		ProblemCount: 10,
		KnowledgeTags: []report.KnowledgeTagStat{
			{KnowledgeTag: "高数", ProblemCount: 6, WrongCount: 2},
			{KnowledgeTag: "英语", ProblemCount: 4, WrongCount: 1},
		},
	})

	cases := []struct {
		name    string
		run     func() error
		wantErr error
	}{
		{
			name:    "empty actor",
			run:     func() error { _, err := svc.Weekly(context.Background(), " "); return err },
			wantErr: report.ErrInvalidActor,
		},
		{
			name:    "no active space",
			run:     func() error { _, err := svc.Weekly(context.Background(), "user-no-space"); return err },
			wantErr: apperr.ErrNoActiveSpace,
		},
		{
			name: "cross-user space query denied",
			run: func() error {
				_, err := svc.QueryWeeklyReport(context.Background(), "user-2", "space-1", report.QueryOpts{})
				return err
			},
			wantErr: report.ErrNotFound,
		},
		{
			name: "empty space in QueryWeeklyReport",
			run: func() error {
				_, err := svc.QueryWeeklyReport(context.Background(), "user-1", " ", report.QueryOpts{})
				return err
			},
			wantErr: apperr.ErrNoActiveSpace,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if err := tc.run(); !errors.Is(err, tc.wantErr) {
				t.Fatalf("err = %v, want %v", err, tc.wantErr)
			}
		})
	}

	filtered, err := svc.QueryWeeklyReport(context.Background(), "user-1", "space-1", report.QueryOpts{
		KnowledgeTag: "高数",
	})
	if err != nil {
		t.Fatalf("QueryWeeklyReport failed: %v", err)
	}
	if len(filtered.KnowledgeTags) != 1 || filtered.KnowledgeTags[0].KnowledgeTag != "高数" {
		t.Fatalf("filtered tags = %+v", filtered.KnowledgeTags)
	}
}

func TestInterpretWeeklyStreamingAndFallback(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 4, 0, 0, 0, time.UTC)}

	t.Run("streams ai events with sequential ids", func(t *testing.T) {
		fakeAI := aifake.New()
		fakeAI.ReportEvents = []ai.HarnessEvent{
			{Event: "start", RequestID: "req-1", Seq: 1},
			{Event: "delta", RequestID: "req-1", Seq: 2, Field: "interpretation", Delta: "本周表现稳健，"},
			{Event: "delta", RequestID: "req-1", Seq: 3, Field: "interpretation", Delta: "建议重点复盘高数错题。"},
			{Event: "final", RequestID: "req-1", Seq: 4, ResultJSON: `{"interpretation":"本周表现稳健，建议重点复盘高数错题。"}`},
			{Event: "done", RequestID: "req-1", Seq: 5},
		}
		svc, store := newTestService(t, clk, fakeAI)
		store.SetActiveSpace("user-1", "space-1")

		var gotEvents []report.StreamEvent
		res, err := svc.InterpretWeekly(context.Background(), "user-1", nil, func(ev report.StreamEvent) error {
			gotEvents = append(gotEvents, ev)
			return nil
		})
		if err != nil {
			t.Fatalf("InterpretWeekly failed: %v", err)
		}
		if res.Source != report.SourceServerAI || res.Text != "本周表现稳健，建议重点复盘高数错题。" {
			t.Fatalf("unexpected interpretation: %+v", res)
		}
		if len(gotEvents) != 5 || gotEvents[4].Event != "done" || gotEvents[4].Seq != 5 {
			t.Fatalf("unexpected stream events: %+v", gotEvents)
		}
	})

	t.Run("ai failure degrades gracefully to rule summary", func(t *testing.T) {
		svc, store := newTestService(t, clk, failingAI{err: apperr.UpstreamDown("down", nil)})
		store.SetActiveSpace("user-1", "space-1")
		store.SetReport("user-1", "space-1", report.WeeklyReport{
			TaskCount:          5,
			CompletedTaskCount: 4,
			ProblemCount:       12,
			CorrectCount:       9,
			ReciteCount:        3,
			AverageAccuracy:    91.5,
			WrongCount:         2,
		})

		var events []report.StreamEvent
		res, err := svc.InterpretWeekly(context.Background(), "user-1", nil, func(ev report.StreamEvent) error {
			events = append(events, ev)
			return nil
		})
		if err != nil {
			t.Fatalf("expected graceful fallback, got err: %v", err)
		}
		if res.Source != report.SourceRule || !strings.Contains(res.Text, "12 道") {
			t.Fatalf("unexpected rule fallback: %+v", res)
		}
		if len(events) != 4 || events[0].Event != "start" || events[3].Event != "done" {
			t.Fatalf("unexpected fallback frames: %+v", events)
		}
	})
}

func TestStreamFeatureText(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 4, 0, 0, 0, time.UTC)}
	fakeAI := aifake.New()
	fakeAI.ReaderEvents = []ai.HarnessEvent{
		{Event: "start", Seq: 1},
		{Event: "delta", Seq: 2, Field: "reply", Delta: "今日学习总结：完成全部高数任务。"},
		{Event: "final", Seq: 3, ResultJSON: `{"reply":"今日学习总结：完成全部高数任务。"}`},
		{Event: "done", Seq: 4},
	}
	svc, store := newTestService(t, clk, fakeAI)
	store.SetActiveSpace("user-1", "space-1")

	badCases := []struct {
		name    string
		userID  string
		input   report.FeatureTextInput
		wantErr error
	}{
		{
			name:    "invalid scene",
			userID:  "user-1",
			input:   report.FeatureTextInput{Scene: "other", Prompt: "p", Context: "c"},
			wantErr: report.ErrInvalidInput,
		},
		{
			name:    "empty prompt",
			userID:  "user-1",
			input:   report.FeatureTextInput{Scene: report.SceneSummary, Prompt: " ", Context: "c"},
			wantErr: report.ErrInvalidInput,
		},
		{
			name:    "empty context",
			userID:  "user-1",
			input:   report.FeatureTextInput{Scene: report.SceneRemark, Prompt: "p", Context: ""},
			wantErr: report.ErrInvalidInput,
		},
		{
			name:    "no active space",
			userID:  "user-2",
			input:   report.FeatureTextInput{Scene: report.SceneSummary, Prompt: "p", Context: "c"},
			wantErr: apperr.ErrNoActiveSpace,
		},
	}
	for _, tc := range badCases {
		t.Run(tc.name, func(t *testing.T) {
			if _, err := svc.StreamFeatureText(context.Background(), tc.userID, tc.input, nil); !errors.Is(err, tc.wantErr) {
				t.Fatalf("err = %v, want %v", err, tc.wantErr)
			}
		})
	}

	var got int
	res, err := svc.StreamFeatureText(context.Background(), "user-1", report.FeatureTextInput{
		Scene:   report.SceneSummary,
		Prompt:  "请总结今日进度",
		Context: "完成高数 2 节、背诵 1 篇",
	}, func(report.StreamEvent) error {
		got++
		return nil
	})
	if err != nil {
		t.Fatalf("StreamFeatureText failed: %v", err)
	}
	if got != 4 || res.Source != report.SourceServerAI || !strings.Contains(res.Text, "今日学习总结") {
		t.Fatalf("unexpected feature text result: got=%d res=%+v", got, res)
	}
}

func TestInterpretAndFeatureErrorAndCancelledTrapped(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 4, 0, 0, 0, time.UTC)}

	t.Run("interpret traps error event and never triggers rule fallback", func(t *testing.T) {
		fakeAI := aifake.New()
		fakeAI.ReportEvents = []ai.HarnessEvent{
			{Event: "delta", RequestID: "req-e1", Seq: 1, Field: "interpretation", Delta: "部分"},
			{Event: "error", RequestID: "req-e1", Seq: 2, ErrorCode: "5021", ErrorMessage: "upstream timeout"},
		}
		svc, store := newTestService(t, clk, fakeAI)
		store.SetActiveSpace("user-1", "space-1")

		var got []report.StreamEvent
		_, err := svc.InterpretWeekly(context.Background(), "user-1", nil, func(ev report.StreamEvent) error {
			got = append(got, ev)
			return nil
		})
		var bizErr *apperr.Error
		if !errors.As(err, &bizErr) || bizErr.Code != apperr.CodeUpstreamTimeout {
			t.Fatalf("err = %v, want 5021", err)
		}
		if len(got) != 1 || got[0].Event != "delta" {
			t.Fatalf("unexpected forwarded events: %+v", got)
		}
	})

	t.Run("interpret traps immediate error event without rule fallback", func(t *testing.T) {
		fakeAI := aifake.New()
		fakeAI.ReportEvents = []ai.HarnessEvent{
			{Event: "error", RequestID: "req-e2", Seq: 1, ErrorCode: "5020", ErrorMessage: "provider error"},
		}
		svc, store := newTestService(t, clk, fakeAI)
		store.SetActiveSpace("user-1", "space-1")

		var got []report.StreamEvent
		_, err := svc.InterpretWeekly(context.Background(), "user-1", nil, func(ev report.StreamEvent) error {
			got = append(got, ev)
			return nil
		})
		var bizErr *apperr.Error
		if !errors.As(err, &bizErr) || bizErr.Code != apperr.CodeUpstreamFailed {
			t.Fatalf("err = %v, want 5020", err)
		}
		if len(got) != 0 {
			t.Fatalf("expected zero forwarded events (no rule fallback), got %+v", got)
		}
	})

	t.Run("interpret traps cancelled event without rule fallback", func(t *testing.T) {
		fakeAI := aifake.New()
		fakeAI.ReportEvents = []ai.HarnessEvent{{Event: "cancelled", Seq: 1}}
		svc, store := newTestService(t, clk, fakeAI)
		store.SetActiveSpace("user-1", "space-1")

		var got []report.StreamEvent
		_, err := svc.InterpretWeekly(context.Background(), "user-1", nil, func(ev report.StreamEvent) error {
			got = append(got, ev)
			return nil
		})
		if !errors.Is(err, context.Canceled) {
			t.Fatalf("err = %v, want context.Canceled", err)
		}
		if len(got) != 0 {
			t.Fatalf("expected zero forwarded events on cancelled, got %+v", got)
		}
	})

	t.Run("feature text traps error and cancelled events", func(t *testing.T) {
		fakeAI := aifake.New()
		fakeAI.ReaderEvents = []ai.HarnessEvent{
			{Event: "error", ErrorCode: "4290", ErrorMessage: "rate limited"},
		}
		svc, store := newTestService(t, clk, fakeAI)
		store.SetActiveSpace("user-1", "space-1")

		var got []report.StreamEvent
		_, err := svc.StreamFeatureText(context.Background(), "user-1", report.FeatureTextInput{
			Scene: report.SceneSummary, Prompt: "总结", Context: "上下文",
		}, func(ev report.StreamEvent) error {
			got = append(got, ev)
			return nil
		})
		var bizErr *apperr.Error
		if !errors.As(err, &bizErr) || bizErr.Code != apperr.CodeRateLimited {
			t.Fatalf("err = %v, want 4290", err)
		}
		if len(got) != 0 {
			t.Fatalf("expected zero forwarded events, got %+v", got)
		}

		fakeAI.ReaderEvents = []ai.HarnessEvent{{Event: "cancelled"}}
		_, err = svc.StreamFeatureText(context.Background(), "user-1", report.FeatureTextInput{
			Scene: report.SceneSummary, Prompt: "总结", Context: "上下文",
		}, nil)
		if !errors.Is(err, context.Canceled) {
			t.Fatalf("cancelled err = %v, want context.Canceled", err)
		}
	})
}
