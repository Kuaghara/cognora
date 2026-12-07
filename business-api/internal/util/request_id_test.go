package util

import (
	"context"
	"strings"
	"testing"
)

func TestNewRequestIDIsNonEmpty(t *testing.T) {
	id := NewRequestID()
	if id == "" {
		t.Fatal("NewRequestID returned an empty value")
	}
	if NormalizeRequestID(id) != id {
		t.Fatalf("generated ID is not accepted by NormalizeRequestID: %q", id)
	}
}

func TestNormalizeRequestID(t *testing.T) {
	tests := []struct {
		name  string
		input string
		want  string
	}{
		{name: "plain", input: "abc-123", want: "abc-123"},
		{name: "trimmed", input: "  trace:01  ", want: "trace:01"},
		{name: "empty", input: " ", want: ""},
		{name: "control character", input: "abc\n123", want: ""},
		{name: "too long", input: strings.Repeat("a", maxRequestIDLen+1), want: ""},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := NormalizeRequestID(tt.input); got != tt.want {
				t.Fatalf("NormalizeRequestID(%q) = %q, want %q", tt.input, got, tt.want)
			}
		})
	}
}

func TestRequestIDContext(t *testing.T) {
	ctx := WithRequestID(context.Background(), "req-1")
	got, ok := RequestIDFromContext(ctx)
	if !ok || got != "req-1" {
		t.Fatalf("RequestIDFromContext() = %q, %v", got, ok)
	}
}
