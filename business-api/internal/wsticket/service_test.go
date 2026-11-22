package wsticket

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"strings"
	"testing"
	"time"
)

func TestServiceIssueBindsActiveSpacePurposeAndResourceWithHashedToken(t *testing.T) {
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	generator := &fakeTokenGenerator{
		next: GeneratedTicket{Raw: "opaque-one-time-ticket", Hash: fakeHash("opaque-one-time-ticket")},
	}
	repository := &fakeRepository{}
	service, err := NewService(Dependencies{
		Repository: repository,
		Generator:  generator,
		Clock:      fakeClock{now: now},
	})
	if err != nil {
		t.Fatalf("NewService() error = %v", err)
	}

	result, err := service.Issue(context.Background(), IssueInput{
		UserPublicID: "usr_owner",
		Purpose:      " recite ",
		ResourceID:   "recite_01",
	})
	if err != nil {
		t.Fatalf("Issue() error = %v", err)
	}
	if result.Ticket != "opaque-one-time-ticket" {
		t.Fatalf("ticket = %q", result.Ticket)
	}
	if !result.ExpiresAt.Equal(now.Add(DefaultTTL)) {
		t.Fatalf("expiresAt = %s, want %s", result.ExpiresAt, now.Add(DefaultTTL))
	}
	if repository.createCalls != 1 {
		t.Fatalf("CreateForActiveSpace calls = %d, want 1", repository.createCalls)
	}
	created := repository.lastCreate
	if created.UserPublicID != "usr_owner" || created.Purpose != PurposeRecite || created.ResourceID != "recite_01" {
		t.Fatalf("created ticket = %#v", created)
	}
	if created.TokenHash != fakeHash("opaque-one-time-ticket") {
		t.Fatalf("token hash = %q", created.TokenHash)
	}
	if created.CreatedAt != now || created.ExpiresAt != now.Add(DefaultTTL) {
		t.Fatalf("ticket times = %s..%s", created.CreatedAt, created.ExpiresAt)
	}
}

func TestServiceIssueRejectsInvalidBindingWithoutPersistence(t *testing.T) {
	tests := []struct {
		name  string
		input IssueInput
	}{
		{name: "missing user", input: IssueInput{Purpose: PurposeRecite}},
		{name: "invalid purpose", input: IssueInput{UserPublicID: "usr_owner", Purpose: "OTHER"}},
		{name: "resource too long", input: IssueInput{
			UserPublicID: "usr_owner",
			Purpose:      PurposeReading,
			ResourceID:   strings.Repeat("a", MaxResourceIDRunes+1),
		}},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			repository := &fakeRepository{}
			service, err := NewService(Dependencies{
				Repository: repository,
				Generator:  &fakeTokenGenerator{next: GeneratedTicket{Raw: "ticket", Hash: fakeHash("ticket")}},
				Clock:      fakeClock{now: time.Now()},
			})
			if err != nil {
				t.Fatalf("NewService() error = %v", err)
			}
			_, err = service.Issue(context.Background(), test.input)
			if !errors.Is(err, ErrInvalidInput) {
				t.Fatalf("Issue() error = %v, want ErrInvalidInput", err)
			}
			if repository.createCalls != 0 {
				t.Fatalf("CreateForActiveSpace calls = %d, want 0", repository.createCalls)
			}
		})
	}
}

func TestServiceIssuePropagatesNoActiveSpace(t *testing.T) {
	repository := &fakeRepository{createErr: ErrNoActiveSpace}
	service, err := NewService(Dependencies{
		Repository: repository,
		Generator:  &fakeTokenGenerator{next: GeneratedTicket{Raw: "ticket", Hash: fakeHash("ticket")}},
		Clock:      fakeClock{now: time.Now()},
	})
	if err != nil {
		t.Fatalf("NewService() error = %v", err)
	}
	_, err = service.Issue(context.Background(), IssueInput{
		UserPublicID: "usr_owner",
		Purpose:      PurposeAssistant,
		ResourceID:   "conversation-1",
	})
	if !errors.Is(err, ErrNoActiveSpace) {
		t.Fatalf("Issue() error = %v, want ErrNoActiveSpace", err)
	}
}

func TestServiceConsumeHashesAndNormalizesLookup(t *testing.T) {
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	expected := ConsumedTicket{
		UserPublicID:  "usr_owner",
		SpacePublicID: "space_current",
		Purpose:       PurposeReading,
		ResourceID:    "material_1",
		ExpiresAt:     now.Add(time.Minute),
	}
	repository := &fakeRepository{consumeResult: expected}
	service, err := NewService(Dependencies{
		Repository: repository,
		Generator:  &fakeTokenGenerator{},
		Clock:      fakeClock{now: now},
	})
	if err != nil {
		t.Fatalf("NewService() error = %v", err)
	}

	result, err := service.Consume(context.Background(), ConsumeInput{
		Ticket:     "raw-ticket",
		Purpose:    " reading ",
		ResourceID: "material_1",
	})
	if err != nil {
		t.Fatalf("Consume() error = %v", err)
	}
	if result != expected {
		t.Fatalf("Consume() = %#v, want %#v", result, expected)
	}
	if repository.lastConsume.TokenHash != fakeHash("raw-ticket") {
		t.Fatalf("token hash = %q", repository.lastConsume.TokenHash)
	}
	if repository.lastConsume.Purpose != PurposeReading || repository.lastConsume.ResourceID != "material_1" {
		t.Fatalf("consume request = %#v", repository.lastConsume)
	}
	if repository.lastConsume.Now != now {
		t.Fatalf("consume now = %s, want %s", repository.lastConsume.Now, now)
	}
}

func TestServiceConsumeCollapsesRepositoryFailure(t *testing.T) {
	repository := &fakeRepository{consumeErr: ErrInvalidTicket}
	service, err := NewService(Dependencies{
		Repository: repository,
		Generator:  &fakeTokenGenerator{},
		Clock:      fakeClock{now: time.Now()},
	})
	if err != nil {
		t.Fatalf("NewService() error = %v", err)
	}
	_, err = service.Consume(context.Background(), ConsumeInput{
		Ticket:  "used-ticket",
		Purpose: PurposeRecite,
	})
	if !errors.Is(err, ErrInvalidTicket) {
		t.Fatalf("Consume() error = %v, want ErrInvalidTicket", err)
	}
}

func TestSecureTokenGeneratorProducesOpaqueUniqueTickets(t *testing.T) {
	generator := SecureTokenGenerator{}
	first, err := generator.New()
	if err != nil {
		t.Fatalf("New() error = %v", err)
	}
	second, err := generator.New()
	if err != nil {
		t.Fatalf("New() error = %v", err)
	}
	if first.Raw == "" || first.Raw == second.Raw {
		t.Fatalf("tickets are empty or identical: %q %q", first.Raw, second.Raw)
	}
	if len(first.Raw) != 43 {
		t.Fatalf("ticket length = %d, want 43", len(first.Raw))
	}
	if first.Hash != generator.Hash(first.Raw) {
		t.Fatalf("hash mismatch for raw ticket")
	}
	if len(first.Hash) != 64 {
		t.Fatalf("hash length = %d, want 64", len(first.Hash))
	}
	if _, err := hex.DecodeString(first.Hash); err != nil {
		t.Fatalf("hash is not hexadecimal: %v", err)
	}
}

func TestNewServiceValidatesDependenciesAndOptions(t *testing.T) {
	if _, err := NewService(Dependencies{}); err == nil {
		t.Fatal("NewService() error = nil, want repository error")
	}
	service, err := NewService(Dependencies{Repository: &fakeRepository{}})
	if err != nil {
		t.Fatalf("NewService() error = %v", err)
	}
	if service.ttl != DefaultTTL {
		t.Fatalf("default TTL = %s", service.ttl)
	}
	if _, err := NewService(Dependencies{Repository: &fakeRepository{}}, WithTTL(0)); err == nil {
		t.Fatal("WithTTL(0) unexpectedly succeeded")
	}
	if _, err := NewService(Dependencies{Repository: &fakeRepository{}}, WithTokenGenerator(nil)); err == nil {
		t.Fatal("WithTokenGenerator(nil) unexpectedly succeeded")
	}
	if _, err := NewService(Dependencies{Repository: &fakeRepository{}}, WithClock(nil)); err == nil {
		t.Fatal("WithClock(nil) unexpectedly succeeded")
	}
}

type fakeClock struct{ now time.Time }

func (f fakeClock) Now() time.Time { return f.now }

type fakeTokenGenerator struct {
	next GeneratedTicket
	err  error
}

func (f *fakeTokenGenerator) New() (GeneratedTicket, error) {
	return f.next, f.err
}

func (f *fakeTokenGenerator) Hash(raw string) string { return fakeHash(raw) }

type fakeRepository struct {
	createCalls   int
	lastCreate    NewTicket
	createResult  TicketRecord
	createErr     error
	lastConsume   ConsumeRequest
	consumeResult ConsumedTicket
	consumeErr    error
}

func (f *fakeRepository) CreateForActiveSpace(_ context.Context, ticket NewTicket) (TicketRecord, error) {
	f.createCalls++
	f.lastCreate = ticket
	return f.createResult, f.createErr
}

func (f *fakeRepository) Consume(_ context.Context, request ConsumeRequest) (ConsumedTicket, error) {
	f.lastConsume = request
	return f.consumeResult, f.consumeErr
}

func fakeHash(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])
}
