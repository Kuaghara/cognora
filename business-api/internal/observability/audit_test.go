package observability

import (
	"bytes"
	"context"
	"encoding/json"
	"strings"
	"testing"
	"time"
)

func TestJSONAuditWriterSanitizesPathAndSecretValues(t *testing.T) {
	now := time.Date(2026, time.November, 21, 9, 30, 0, 0, time.UTC)
	var output bytes.Buffer
	writer, err := NewJSONAuditWriter(&output, ClockFunc(func() time.Time { return now }))
	if err != nil {
		t.Fatalf("NewJSONAuditWriter() error = %v", err)
	}

	event := AuditEvent{
		RequestID:    "req-123",
		UserPublicID: "usr_123",
		SpaceID:      "spc_123",
		Method:       "post",
		Path:         "/api/spaces/spc_123?token=super-secret#fragment",
		Status:       201,
		DurationMS:   17,
		Tool:         "plan_update",
		Action:       "preview",
		Result:       "success",
	}
	if err := writer.Write(context.Background(), event); err != nil {
		t.Fatalf("Write() error = %v", err)
	}

	raw := output.String()
	for _, forbidden := range []string{"super-secret", "token=", "fragment"} {
		if strings.Contains(raw, forbidden) {
			t.Fatalf("audit output contains %q: %s", forbidden, raw)
		}
	}

	var decoded map[string]any
	if err := json.Unmarshal(output.Bytes(), &decoded); err != nil {
		t.Fatalf("decode audit JSON: %v", err)
	}
	if got := decoded["path"]; got != "/api/spaces/spc_123" {
		t.Fatalf("path = %v", got)
	}
	if got := decoded["duration"]; got != float64(17) {
		t.Fatalf("duration = %v, want 17", got)
	}
	if got := decoded["timestamp"]; got != now.Format(time.RFC3339) {
		t.Fatalf("timestamp = %v", got)
	}
}

func TestSanitizeAuditEventRedactsSecretShapesAndControls(t *testing.T) {
	event := SanitizeAuditEvent(AuditEvent{
		RequestID: "req\n123",
		Tool:      "Bearer abc.def.ghi",
		Action:    "cookie: session=abc",
		Result:    "failed",
	})

	if event.RequestID != "req 123" {
		t.Fatalf("request ID = %q", event.RequestID)
	}
	if event.Tool != auditRedactedValue {
		t.Fatalf("tool = %q, want %q", event.Tool, auditRedactedValue)
	}
	if event.Action != auditRedactedValue {
		t.Fatalf("action = %q, want %q", event.Action, auditRedactedValue)
	}
}

func TestNewJSONAuditWriterRequiresOutput(t *testing.T) {
	if _, err := NewJSONAuditWriter(nil, nil); err == nil {
		t.Fatal("nil output was accepted")
	}
}
