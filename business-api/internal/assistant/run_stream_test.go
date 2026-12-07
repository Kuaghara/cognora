package assistant_test

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

func TestRunStreamEvictionResyncingDeliversFinalDone(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	// Small 400-byte cap triggers eviction on multi-chunk output while preserving completion frames.
	stream := assistant.NewRunStream("run-1", "req-1", 400, clk)
	stream.Publish(assistant.StreamEvent{Event: "start"})
	for i := 0; i < 10; i++ {
		stream.Publish(assistant.StreamEvent{
			Event: "delta",
			Field: "reply",
			Delta: strings.Repeat("x", 60),
		})
	}
	_, minSeq, lastSeq, evicted, _ := stream.Stats()
	if !evicted || minSeq <= 2 || lastSeq != 11 {
		t.Fatalf("unexpected eviction stats: minSeq=%d lastSeq=%d evicted=%v", minSeq, lastSeq, evicted)
	}

	// Reconnect with 0 < afterSeq < minSeq while stream is still open: must emit resyncing and stay open.
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	gotCh := make(chan []assistant.StreamEvent, 1)
	errCh := make(chan error, 1)
	tg := cognorautil.NewTaskGroup(nil)
	tg.Go(ctx, "resync-sub", func(c context.Context) {
		var collected []assistant.StreamEvent
		err := stream.Subscribe(c, 1, func(ev assistant.StreamEvent) error {
			collected = append(collected, ev)
			return nil
		})
		gotCh <- collected
		errCh <- err
	})

	// Publish more deltas (must be skipped by resyncing subscriber), then final + done.
	time.Sleep(15 * time.Millisecond)
	stream.Publish(assistant.StreamEvent{Event: "delta", Field: "reply", Delta: "partial-tail"})
	stream.Publish(assistant.StreamEvent{Event: "final", Result: json.RawMessage(`{"reply":"完整回答"}`)})
	stream.Publish(assistant.StreamEvent{Event: "done"})
	stream.Close()

	if err := <-errCh; err != nil {
		t.Fatalf("Subscribe(resyncing) error = %v", err)
	}
	events := <-gotCh
	if len(events) != 3 {
		t.Fatalf("expected [stage(resyncing), final, done], got %d events: %+v", len(events), events)
	}
	if events[0].Event != "stage" || events[0].Stage != "resyncing" {
		t.Fatalf("event[0] = %+v, want stage(resyncing)", events[0])
	}
	if events[1].Event != "final" || !strings.Contains(string(events[1].Result), "完整回答") {
		t.Fatalf("event[1] = %+v, want complete final", events[1])
	}
	if events[2].Event != "done" {
		t.Fatalf("event[2] = %+v, want done", events[2])
	}
	tg.Wait()
}

func TestRunStreamNormalReplayAfterSeq(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	stream := assistant.NewRunStream("run-2", "req-2", 256*1024, clk)
	s1 := stream.Publish(assistant.StreamEvent{Event: "start"})
	s2 := stream.Publish(assistant.StreamEvent{Event: "delta", Field: "reply", Delta: "A"})
	s3 := stream.Publish(assistant.StreamEvent{Event: "delta", Field: "reply", Delta: "B"})
	s4 := stream.Publish(assistant.StreamEvent{Event: "final", Result: json.RawMessage(`{"reply":"AB"}`)})
	s5 := stream.Publish(assistant.StreamEvent{Event: "done"})
	stream.Close()
	if s1 != 1 || s2 != 2 || s3 != 3 || s4 != 4 || s5 != 5 {
		t.Fatalf("seq not monotonic: %d %d %d %d %d", s1, s2, s3, s4, s5)
	}

	var replayed []assistant.StreamEvent
	if err := stream.Subscribe(context.Background(), 2, func(ev assistant.StreamEvent) error {
		replayed = append(replayed, ev)
		return nil
	}); err != nil {
		t.Fatal(err)
	}
	if len(replayed) != 3 || replayed[0].Seq != 3 || replayed[1].Seq != 4 || replayed[2].Seq != 5 {
		t.Fatalf("replayed after seq=2 = %+v", replayed)
	}
}

func TestRunManagerCapsAndRetentionTTL(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	cfg := assistant.StreamCfg{
		MaxConcurrentRuns: 1,
		RetainedRunsMax:   2,
		RetainedTTL:       60 * time.Second,
		RunMaxDuration:    5 * time.Second,
	}
	svc, repo, aiStub, _, _ := setupAssistantEnv(t, clk, cfg)
	ctx := context.Background()
	conv1, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "C1"})
	if err != nil {
		t.Fatal(err)
	}
	conv2, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "C2"})
	if err != nil {
		t.Fatal(err)
	}

	gate := make(chan struct{})
	started := make(chan struct{}, 1)
	aiStub.setHandler(func(c context.Context, _ turnCall, emit func(string, string, string)) error {
		select {
		case started <- struct{}{}:
		default:
		}
		select {
		case <-gate:
			emit("delta", "reply", "ok")
			emit("final", "", `{"reply":"ok","model":"deepseek-flash"}`)
			return nil
		case <-c.Done():
			return c.Err()
		}
	})

	h1, err := svc.SendMessage(ctx, "usr-1", conv1.ID, assistant.SendMsgInput{
		Content:         "q1",
		ClientMessageID: "cm-cap-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	<-started

	// Second concurrent run exceeds MaxConcurrentRuns=1 -> 4093.
	if _, err := svc.SendMessage(ctx, "usr-1", conv2.ID, assistant.SendMsgInput{
		Content:         "q2",
		ClientMessageID: "cm-cap-2",
	}); !errors.Is(err, assistant.ErrRunBusy) {
		t.Fatalf("second concurrent run error = %v, want 4093", err)
	}

	close(gate)
	if err := h1.Stream(ctx, func(assistant.StreamEvent) error { return nil }); err != nil {
		t.Fatal(err)
	}

	// Within 60s retention: Subscribe returns in-memory stream (ReplayOnly == false).
	hRetained, err := svc.Subscribe(ctx, "usr-1", h1.RunID, 0)
	if err != nil || hRetained.ReplayOnly {
		t.Fatalf("within 60s Subscribe = (%+v, %v), want live retained stream", hRetained, err)
	}

	// After >60s retention: evicted from RunManager, Subscribe falls back to MySQL replay.
	clk.Advance(61 * time.Second)
	hFallback, err := svc.Subscribe(ctx, "usr-1", h1.RunID, 0)
	if err != nil || !hFallback.ReplayOnly {
		t.Fatalf("post-60s Subscribe = (%+v, %v), want ReplayOnly=true", hFallback, err)
	}
	var dbEvents []assistant.StreamEvent
	if err := hFallback.Stream(ctx, func(ev assistant.StreamEvent) error {
		dbEvents = append(dbEvents, ev)
		return nil
	}); err != nil {
		t.Fatal(err)
	}
	if len(dbEvents) != 3 || dbEvents[1].Event != "final" || dbEvents[2].Event != "done" {
		t.Fatalf("post-60s DB replay events = %+v", dbEvents)
	}
	if repo.TableCounts()["runs"] != 1 {
		t.Fatalf("expected 1 persisted run, got %v", repo.TableCounts())
	}
}
