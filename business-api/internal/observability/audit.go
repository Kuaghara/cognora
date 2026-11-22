package observability

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/url"
	"strings"
	"sync"
	"time"
	"unicode"
)

const (
	auditRedactedValue = "[REDACTED]"
	maxAuditTokenLen   = 128
	maxAuditPathLen    = 2048
)

// AuditEvent is a deliberately closed-world structured audit record.
//
// Callers must not put request/response bodies, headers, cookies, access
// tokens, passwords, prompts, private document contents, or raw provider
// errors into this record. Path is normalized without query or fragment.
type AuditEvent struct {
	Timestamp    time.Time `json:"timestamp"`
	RequestID    string    `json:"requestId"`
	UserPublicID string    `json:"userPublicId"`
	SpaceID      string    `json:"spaceId"`
	Method       string    `json:"method"`
	Path         string    `json:"path"`
	Status       int       `json:"status"`
	DurationMS   int64     `json:"duration"`
	Tool         string    `json:"tool"`
	Action       string    `json:"action"`
	Result       string    `json:"result"`
}

// AuditWriter persists one structured audit event.
type AuditWriter interface {
	Write(ctx context.Context, event AuditEvent) error
}

// AuditWriterFunc adapts a function to AuditWriter.
type AuditWriterFunc func(ctx context.Context, event AuditEvent) error

// Write implements AuditWriter.
func (f AuditWriterFunc) Write(ctx context.Context, event AuditEvent) error {
	if f == nil {
		return nil
	}
	return f(ctx, event)
}

// JSONAuditWriter emits one sanitized JSON object per event.
type JSONAuditWriter struct {
	mu      sync.Mutex
	encoder *json.Encoder
	clock   Clock
}

// NewJSONAuditWriter creates a JSON-lines audit writer.
func NewJSONAuditWriter(output io.Writer, clock Clock) (*JSONAuditWriter, error) {
	if output == nil {
		return nil, errors.New("audit output is required")
	}
	if clock == nil {
		clock = SystemClock{}
	}
	return &JSONAuditWriter{
		encoder: json.NewEncoder(output),
		clock:   clock,
	}, nil
}

// Write sanitizes and serializes an audit event.
func (w *JSONAuditWriter) Write(ctx context.Context, event AuditEvent) error {
	if err := ctx.Err(); err != nil {
		return err
	}
	event = SanitizeAuditEvent(event)
	if event.Timestamp.IsZero() && w.clock != nil {
		event.Timestamp = w.clock.Now().UTC()
	}

	w.mu.Lock()
	defer w.mu.Unlock()
	return w.encoder.Encode(event)
}

// SanitizeAuditEvent strips query/fragment data, control characters, and
// secret-shaped values while bounding field lengths.
func SanitizeAuditEvent(event AuditEvent) AuditEvent {
	if event.DurationMS < 0 {
		event.DurationMS = 0
	}
	event.RequestID = cleanAuditToken(event.RequestID, maxAuditTokenLen)
	event.UserPublicID = cleanAuditToken(event.UserPublicID, maxAuditTokenLen)
	event.SpaceID = cleanAuditToken(event.SpaceID, maxAuditTokenLen)
	event.Method = strings.ToUpper(cleanAuditToken(event.Method, 16))
	event.Path = sanitizeAuditPath(event.Path)
	event.Tool = cleanAuditToken(event.Tool, maxAuditTokenLen)
	event.Action = cleanAuditToken(event.Action, maxAuditTokenLen)
	event.Result = cleanAuditToken(event.Result, maxAuditTokenLen)
	return event
}

func sanitizeAuditPath(path string) string {
	path = strings.TrimSpace(path)
	if path == "" {
		return ""
	}

	if parsed, err := url.ParseRequestURI(path); err == nil {
		path = parsed.EscapedPath()
	} else if index := strings.IndexAny(path, "?#"); index >= 0 {
		path = path[:index]
	}

	path = strings.Map(func(char rune) rune {
		if unicode.IsControl(char) {
			return -1
		}
		return char
	}, path)
	if !strings.HasPrefix(path, "/") {
		path = "/" + path
	}
	return truncateAuditField(path, maxAuditPathLen)
}

func cleanAuditToken(value string, limit int) string {
	value = strings.TrimSpace(value)
	if value == "" {
		return ""
	}
	value = strings.Map(func(char rune) rune {
		if unicode.IsControl(char) {
			return ' '
		}
		return char
	}, value)
	value = strings.Join(strings.Fields(value), " ")
	if looksLikeAuditSecret(value) {
		return auditRedactedValue
	}
	return truncateAuditField(value, limit)
}

func looksLikeAuditSecret(value string) bool {
	lower := strings.ToLower(value)
	if strings.HasPrefix(lower, "bearer ") ||
		strings.HasPrefix(lower, "basic ") ||
		strings.HasPrefix(lower, "eyj") {
		return true
	}
	for _, marker := range []string{
		"password=",
		"password:",
		"token=",
		"token:",
		"api_key=",
		"apikey=",
		"secret=",
		"authorization:",
		"cookie:",
	} {
		if strings.Contains(lower, marker) {
			return true
		}
	}
	return false
}

func truncateAuditField(value string, limit int) string {
	if limit <= 0 {
		return ""
	}
	runes := []rune(value)
	if len(runes) <= limit {
		return value
	}
	return string(runes[:limit])
}
