package health

import "sync/atomic"

// State tracks whether the process is ready to accept traffic.
type State struct {
	ready atomic.Bool
}

// NewState creates a not-ready health state.
func NewState() *State {
	return &State{}
}

// SetReady updates the readiness state.
func (s *State) SetReady(ready bool) {
	s.ready.Store(ready)
}

// Ready reports the current readiness state.
func (s *State) Ready() bool {
	return s.ready.Load()
}
