package recite

import (
	"context"
	"sync"
)

// TranscriptStore is the in-process handoff for on-device ASR text. A future
// audio WebSocket can replace it without changing business scoring ownership.
type TranscriptStore struct {
	mu      sync.Mutex
	results map[string]ASRResult
}

func NewTranscriptStore() *TranscriptStore {
	return &TranscriptStore{results: make(map[string]ASRResult)}
}

func (s *TranscriptStore) Submit(sessionID string, result ASRResult) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.results[sessionID] = result
	return nil
}

func (s *TranscriptStore) Finalize(_ context.Context, sessionID string) (ASRResult, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	result, ok := s.results[sessionID]
	if !ok {
		return ASRResult{}, ErrASRUnavailable
	}
	delete(s.results, sessionID)
	return result, nil
}

func (s *TranscriptStore) Cancel(_ context.Context, sessionID string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	delete(s.results, sessionID)
	return nil
}

var _ Transcriber = (*TranscriptStore)(nil)
