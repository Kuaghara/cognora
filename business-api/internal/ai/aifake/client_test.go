package aifake

import (
	"context"
	"errors"
	"io"
	"testing"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
)

func TestFakeReplaysEventsAndRecordsRequests(t *testing.T) {
	fake := New()
	fake.TurnEvents = []ai.HarnessEvent{{Event: "delta", Delta: "hi"}, {Event: "done"}}
	fake.StreamChunks = []ai.ASRChunk{{Sequence: 1, Text: "测试", IsFinal: true}}

	var count int
	err := fake.ExecuteTurn(context.Background(), ai.ExecuteTurnReq{
		RunID:    "run-1",
		TurnMode: ai.TurnNewMessage,
	}, func(ai.HarnessEvent) error {
		count++
		return nil
	})
	if err != nil || count != 2 || fake.LastTurnReq == nil || fake.LastTurnReq.RunID != "run-1" {
		t.Fatalf("ExecuteTurn() unexpected: count=%d err=%v req=%+v", count, err, fake.LastTurnReq)
	}

	stream, err := fake.OpenASRStream(context.Background())
	if err != nil {
		t.Fatal(err)
	}
	chunk, err := stream.Recv()
	if err != nil || chunk.Text != "测试" {
		t.Fatalf("Recv() = (%+v, %v)", chunk, err)
	}
	if _, err := stream.Recv(); !errors.Is(err, io.EOF) {
		t.Fatalf("second Recv() error = %v, want io.EOF", err)
	}
}
