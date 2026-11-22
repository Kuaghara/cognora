package leasefake

import (
	"context"
	"sync"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/lease"
)

// Service is a concurrency-safe Run lease fake for unit tests.
type Service struct {
	mu      sync.Mutex
	records map[string]lease.Record
	now     func() time.Time
}

func New() *Service {
	return &Service{
		records: make(map[string]lease.Record),
		now:     func() time.Time { return time.Now().UTC() },
	}
}

func (s *Service) Register(_ context.Context, record lease.Record) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	existing, found := s.records[record.RunID]
	if found {
		if existing.Generation > record.Generation {
			return lease.ErrMismatch
		}
		if existing.Generation == record.Generation && existing.LeaseID != record.LeaseID {
			return lease.ErrMismatch
		}
	}
	s.records[record.RunID] = record
	return nil
}

func (s *Service) Validate(_ context.Context, record lease.Record) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	stored, found := s.records[record.RunID]
	if !found ||
		stored.LeaseID != record.LeaseID ||
		stored.Generation != record.Generation ||
		stored.UserPublicID != record.UserPublicID ||
		stored.SpacePublicID != record.SpacePublicID ||
		stored.ConversationID != record.ConversationID ||
		!stored.ExpiresAt.After(s.now()) {
		return lease.ErrInactive
	}
	return nil
}

func (s *Service) Revoke(_ context.Context, runID string, generation uint64) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	record, found := s.records[runID]
	if found && record.Generation == generation {
		delete(s.records, runID)
	}
	return nil
}

var _ lease.Service = (*Service)(nil)
