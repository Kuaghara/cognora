package cognorautil

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	mysqldriver "github.com/go-sql-driver/mysql"
)

func TestTaskGroupRecoversPanicAndWaits(t *testing.T) {
	var buf bytes.Buffer
	logger := NewLogger(&buf, slog.LevelDebug)
	group := NewTaskGroup(logger)

	var done atomic.Int32
	group.Go(context.Background(), "ok-task", func(ctx context.Context) {
		done.Add(1)
	})
	group.Go(context.Background(), "panic-task", func(ctx context.Context) {
		panic("boom")
	})
	group.Wait()

	if done.Load() != 1 {
		t.Fatalf("done = %d, want 1", done.Load())
	}
	var entry map[string]any
	if err := json.Unmarshal(buf.Bytes(), &entry); err != nil {
		t.Fatalf("expected JSON log output, got %q: %v", buf.String(), err)
	}
	if entry["task"] != "panic-task" || entry["panic"] != "boom" {
		t.Fatalf("unexpected panic log entry: %+v", entry)
	}
}

func TestDetachContextPreservesValues(t *testing.T) {
	parent, cancelParent := context.WithCancel(WithRequestID(context.Background(), "req-123"))
	detached, cancelDetached := DetachContext(parent, time.Second)
	defer cancelDetached()

	cancelParent()
	if detached.Err() != nil {
		t.Fatalf("detached context canceled with parent: %v", detached.Err())
	}
	if got := RequestIDFrom(detached); got != "req-123" {
		t.Fatalf("RequestIDFrom(detached) = %q, want req-123", got)
	}
}

func TestIDsHashAndDuplicateKey(t *testing.T) {
	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	id1, err := NewULID(now)
	if err != nil {
		t.Fatalf("NewULID() error = %v", err)
	}
	id2, err := NewULID(now.Add(time.Millisecond))
	if err != nil {
		t.Fatalf("NewULID() error = %v", err)
	}
	if len(id1) != 26 || len(id2) != 26 || id1 >= id2 {
		t.Fatalf("unexpected ULIDs: %q vs %q", id1, id2)
	}
	prefixed := NewPrefixedID("run")
	if !strings.HasPrefix(prefixed, "run-") || len(prefixed) != 30 {
		t.Fatalf("unexpected prefixed ID: %q", prefixed)
	}
	if got := SHA256Hex("abc"); len(got) != 64 {
		t.Fatalf("SHA256Hex length = %d, want 64", len(got))
	}

	if !IsDuplicateKey(&mysqldriver.MySQLError{Number: 1062}) {
		t.Fatalf("expected MySQL 1062 to be detected as duplicate key")
	}
	if IsDuplicateKey(errors.New("other")) {
		t.Fatalf("unexpected duplicate key detection for generic error")
	}
}

func TestNormalizePage(t *testing.T) {
	tests := []struct {
		name       string
		page, size int
		wantP      int
		wantS      int
		wantOff    int
	}{
		{name: "defaults", page: 0, size: 0, wantP: 1, wantS: 20, wantOff: 0},
		{name: "clamped", page: 2, size: 500, wantP: 2, wantS: 100, wantOff: 100},
		{name: "normal", page: 3, size: 15, wantP: 3, wantS: 15, wantOff: 30},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			p, s, off := NormalizePage(tc.page, tc.size, 100)
			if p != tc.wantP || s != tc.wantS || off != tc.wantOff {
				t.Fatalf("got (%d,%d,%d), want (%d,%d,%d)", p, s, off, tc.wantP, tc.wantS, tc.wantOff)
			}
		})
	}
}
