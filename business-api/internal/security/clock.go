package security

import "time"

// Clock supplies the current time so security primitives can be tested
// deterministically.
type Clock interface {
	Now() time.Time
}

// SystemClock uses the process wall clock.
type SystemClock struct{}

// Now returns the current local time.
func (SystemClock) Now() time.Time {
	return time.Now()
}

func clockOrDefault(clock Clock) Clock {
	if clock == nil {
		return SystemClock{}
	}
	return clock
}
