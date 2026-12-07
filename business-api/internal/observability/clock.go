// Package observability contains cross-cutting runtime helpers that do not
// depend on HTTP, persistence, or business-domain packages.
package observability

import "time"

// Clock makes time-dependent behavior deterministic in tests.
type Clock interface {
	Now() time.Time
}

// SystemClock is the production clock backed by time.Now.
type SystemClock struct{}

// Now implements Clock.
func (SystemClock) Now() time.Time {
	return time.Now()
}

// ClockFunc adapts a function to Clock.
type ClockFunc func() time.Time

// Now implements Clock. A nil ClockFunc falls back to the system clock.
func (f ClockFunc) Now() time.Time {
	if f == nil {
		return time.Now()
	}
	return f()
}
