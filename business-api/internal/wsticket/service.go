package wsticket

import (
	"context"
	"encoding/hex"
	"errors"
	"fmt"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"
)

const maxPublicIDRunes = 64

// Dependencies contains the persistence and deterministic test boundaries.
type Dependencies struct {
	Repository Repository
	Generator  TokenGenerator
	Clock      Clock
}

// Option customizes Service behavior.
type Option func(*Service) error

// WithTokenGenerator overrides secure ticket generation for tests or adapters.
func WithTokenGenerator(generator TokenGenerator) Option {
	return func(service *Service) error {
		if generator == nil {
			return errors.New("websocket ticket generator is required")
		}
		service.generator = generator
		return nil
	}
}

// WithClock overrides the system clock.
func WithClock(clock Clock) Option {
	return func(service *Service) error {
		if clock == nil {
			return errors.New("websocket ticket clock is required")
		}
		service.clock = clock
		return nil
	}
}

// WithTTL overrides the default 60-second lifetime.
func WithTTL(ttl time.Duration) Option {
	return func(service *Service) error {
		if ttl <= 0 {
			return errors.New("websocket ticket TTL must be positive")
		}
		service.ttl = ttl
		return nil
	}
}

// Service issues opaque one-time tickets and consumes them atomically.
type Service struct {
	repository Repository
	generator  TokenGenerator
	clock      Clock
	ttl        time.Duration
}

// NewService constructs the ticket service. Production defaults use a secure
// cryptographic generator and a 60-second TTL.
func NewService(dependencies Dependencies, options ...Option) (*Service, error) {
	if dependencies.Repository == nil {
		return nil, errors.New("websocket ticket repository is required")
	}
	if dependencies.Generator == nil {
		dependencies.Generator = SecureTokenGenerator{}
	}
	if dependencies.Clock == nil {
		dependencies.Clock = systemClock{}
	}

	service := &Service{
		repository: dependencies.Repository,
		generator:  dependencies.Generator,
		clock:      dependencies.Clock,
		ttl:        DefaultTTL,
	}
	for _, option := range options {
		if option == nil {
			continue
		}
		if err := option(service); err != nil {
			return nil, err
		}
	}
	return service, nil
}

// Issue creates a ticket bound to the user's active space, purpose, and resource.
func (s *Service) Issue(ctx context.Context, input IssueInput) (TicketDTO, error) {
	userPublicID, err := normalizePublicID(input.UserPublicID)
	if err != nil {
		return TicketDTO{}, err
	}
	purpose, err := normalizePurpose(input.Purpose)
	if err != nil {
		return TicketDTO{}, err
	}
	resourceID, err := normalizeResourceID(input.ResourceID)
	if err != nil {
		return TicketDTO{}, err
	}
	if resourceID == "" {
		return TicketDTO{}, ErrInvalidInput
	}

	generated, err := s.generator.New()
	if err != nil {
		return TicketDTO{}, fmt.Errorf("generate websocket ticket: %w", err)
	}
	if err := validateTokenHash(generated.Hash); err != nil {
		return TicketDTO{}, fmt.Errorf("generated websocket ticket hash: %w", err)
	}

	now := s.clock.Now().UTC()
	expiresAt := now.Add(s.ttl)
	record, err := s.repository.CreateForActiveSpace(ctx, NewTicket{
		UserPublicID: userPublicID,
		Purpose:      purpose,
		ResourceID:   resourceID,
		TokenHash:    generated.Hash,
		CreatedAt:    now,
		ExpiresAt:    expiresAt,
	})
	if err != nil {
		return TicketDTO{}, err
	}
	if record.ExpiresAt.IsZero() {
		record.ExpiresAt = expiresAt
	}
	return TicketDTO{Ticket: generated.Raw, ExpiresAt: record.ExpiresAt.UTC()}, nil
}

// Consume validates and atomically burns a raw ticket, returning its trusted
// user, space, purpose, and resource binding.
func (s *Service) Consume(ctx context.Context, input ConsumeInput) (ConsumedTicket, error) {
	if input.Ticket == "" || input.Ticket != strings.TrimSpace(input.Ticket) {
		return ConsumedTicket{}, ErrInvalidInput
	}
	purpose, err := normalizePurpose(input.Purpose)
	if err != nil {
		return ConsumedTicket{}, err
	}
	resourceID, err := normalizeResourceID(input.ResourceID)
	if err != nil {
		return ConsumedTicket{}, err
	}

	return s.repository.Consume(ctx, ConsumeRequest{
		TokenHash:  s.generator.Hash(input.Ticket),
		Purpose:    purpose,
		ResourceID: resourceID,
		Now:        s.clock.Now().UTC(),
	})
}

func normalizePublicID(raw string) (string, error) {
	value := strings.TrimSpace(raw)
	if value == "" || utf8.RuneCountInString(value) > maxPublicIDRunes {
		return "", ErrInvalidInput
	}
	for _, r := range value {
		if unicode.IsControl(r) {
			return "", ErrInvalidInput
		}
	}
	return value, nil
}

func normalizePurpose(raw Purpose) (Purpose, error) {
	purpose := Purpose(strings.ToUpper(strings.TrimSpace(string(raw))))
	if !purpose.Valid() {
		return "", ErrInvalidInput
	}
	return purpose, nil
}

func normalizeResourceID(raw string) (string, error) {
	value := strings.TrimSpace(raw)
	if utf8.RuneCountInString(value) > MaxResourceIDRunes {
		return "", ErrInvalidInput
	}
	for _, r := range value {
		if unicode.IsControl(r) {
			return "", ErrInvalidInput
		}
	}
	return value, nil
}

func validateTokenHash(hash string) error {
	if len(hash) != 64 {
		return errors.New("websocket ticket hash must be 64 hexadecimal characters")
	}
	if _, err := hex.DecodeString(hash); err != nil {
		return errors.New("websocket ticket hash must be hexadecimal")
	}
	return nil
}

type systemClock struct{}

func (systemClock) Now() time.Time { return time.Now() }
