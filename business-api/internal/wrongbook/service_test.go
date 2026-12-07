package wrongbook

import (
	"context"
	"errors"
	"strings"
	"testing"
)

type fakeRepository struct {
	space string
	items map[string]Entry
	tags  []KnowledgeTag
	err   error
}

func (r *fakeRepository) ResolveActiveSpaceID(context.Context, string) (string, error) {
	return r.space, r.err
}

func (r *fakeRepository) AddOrIncrement(_ context.Context, _, _ string, item Entry) (Entry, error) {
	if r.items == nil {
		r.items = map[string]Entry{}
	}
	if existing, ok := r.items[item.ItemID]; ok {
		existing.ErrorCount++
		r.items[item.ItemID] = existing
		return existing, nil
	}
	item.ErrorCount = 1
	if item.PublicID == "" {
		item.PublicID = "0001_0001"
	}
	r.items[item.ItemID] = item
	return item, nil
}

func (r *fakeRepository) List(context.Context, string, string, ListOptions) ([]Entry, error) {
	var result []Entry
	for _, item := range r.items {
		result = append(result, item)
	}
	return result, nil
}

func (r *fakeRepository) Get(_ context.Context, _, _, publicID string) (Entry, error) {
	for _, item := range r.items {
		if item.PublicID == publicID {
			return item, nil
		}
	}
	return Entry{}, ErrNotFound
}

func (r *fakeRepository) Update(_ context.Context, _, _ string, item Entry) (Entry, error) {
	r.items[item.ItemID] = item
	return item, nil
}

func (r *fakeRepository) SoftDelete(_ context.Context, _, _, publicID string) error {
	for _, item := range r.items {
		if item.PublicID == publicID {
			delete(r.items, item.ItemID)
			return nil
		}
	}
	return ErrNotFound
}

func (r *fakeRepository) CorrectQuestionBySource(
	_ context.Context,
	_,
	_,
	sourceRecordID,
	correctedText string,
) (bool, error) {
	for key, item := range r.items {
		if item.SourceRecordID == sourceRecordID {
			item.QuestionText = correctedText
			r.items[key] = item
			return true, nil
		}
	}
	return false, nil
}

func (r *fakeRepository) ListKnowledgeTags(context.Context, string) ([]KnowledgeTag, error) {
	return r.tags, nil
}

func (r *fakeRepository) UpsertKnowledgeTag(context.Context, string, string, int) error {
	return nil
}

func TestAddAndIncrement(t *testing.T) {
	repo := &fakeRepository{space: "space1"}
	service, err := NewService(repo)
	if err != nil {
		t.Fatal(err)
	}
	first, err := service.Add(context.Background(), "user1", AddInput{ItemID: "item1", KnowledgeTag: "tag1", Source: SourcePhoto, SourceRecordID: "photo1"})
	if err != nil {
		t.Fatal(err)
	}
	second, err := service.Add(context.Background(), "user1", AddInput{ItemID: "item1", KnowledgeTag: "tag1", Source: SourcePhoto, SourceRecordID: "photo1"})
	if err != nil {
		t.Fatal(err)
	}
	if second.ErrorCount != 2 || first.ErrorCount != 1 {
		t.Fatalf("unexpected counts: first=%d second=%d", first.ErrorCount, second.ErrorCount)
	}
	if first.PublicID == "" || second.PublicID == "" {
		t.Fatal("created wrong-book entries must have a public ID")
	}
}

func TestAddRejectsInvalidInput(t *testing.T) {
	tests := []AddInput{
		{ItemID: "", KnowledgeTag: "tag", Source: SourcePhoto, SourceRecordID: "rec"},
		{ItemID: "item", KnowledgeTag: strings.Repeat("a", 129), Source: SourcePhoto, SourceRecordID: "rec"},
		{ItemID: "item", KnowledgeTag: "tag", Source: SourcePhoto, SourceRecordID: ""},
		{ItemID: "item", KnowledgeTag: "tag", Source: Source("BAD"), SourceRecordID: "rec", Priority: 3},
		{ItemID: "item", KnowledgeTag: "tag", Source: SourcePhoto, SourceRecordID: "rec", Priority: 6},
	}
	service, _ := NewService(&fakeRepository{space: "space"})
	for _, input := range tests {
		if _, err := service.Add(context.Background(), "user", input); !errors.Is(err, ErrInvalidInput) {
			t.Fatalf("expected invalid input, got %v", err)
		}
	}
}

func TestAddManualDefaultsAndPersists(t *testing.T) {
	repo := &fakeRepository{space: "space1"}
	service, _ := NewService(repo)
	created, err := service.AddManual(context.Background(), "user1", AddManualInput{
		QuestionText:  "求 1+1",
		WrongAnswer:   "3",
		CorrectAnswer: "2",
	})
	if err != nil {
		t.Fatal(err)
	}
	if created.Source != SourceManual || created.KnowledgeTag != DefaultKnowledgeTag {
		t.Fatalf("unexpected manual entry: %+v", created)
	}
	if created.Priority != 3 || !strings.HasPrefix(created.ItemID, "manual_") {
		t.Fatalf("manual defaults not applied: %+v", created)
	}
	if created.SourceRecordID != created.ItemID {
		t.Fatalf("manual source ID = %q, want item ID %q", created.SourceRecordID, created.ItemID)
	}
}

func TestAddManualRequiresQuestionAndPropagatesSpaceError(t *testing.T) {
	service, _ := NewService(&fakeRepository{space: "space1"})
	if _, err := service.AddManual(context.Background(), "user1", AddManualInput{}); !errors.Is(err, ErrInvalidInput) {
		t.Fatalf("expected invalid input, got %v", err)
	}

	service, _ = NewService(&fakeRepository{space: "space1", err: ErrNoActiveSpace})
	_, err := service.AddManual(context.Background(), "user1", AddManualInput{QuestionText: "题目"})
	if !errors.Is(err, ErrNoActiveSpace) {
		t.Fatalf("expected no active space, got %v", err)
	}
}

func TestMissingActor(t *testing.T) {
	service, _ := NewService(&fakeRepository{})
	if _, err := service.List(context.Background(), " ", ListOptions{}); !errors.Is(err, ErrInvalidActor) {
		t.Fatalf("expected actor error, got %v", err)
	}
	if _, err := service.Add(context.Background(), "", AddInput{}); !errors.Is(err, ErrInvalidActor) {
		t.Fatalf("expected actor error, got %v", err)
	}
}

func TestDeleteScopedEntry(t *testing.T) {
	repo := &fakeRepository{space: "space", items: map[string]Entry{"item": {PublicID: "0001_0001", ItemID: "item"}}}
	service, _ := NewService(repo)
	if err := service.Delete(context.Background(), "user", "0001_0001"); err != nil {
		t.Fatal(err)
	}
	if err := service.Delete(context.Background(), "user", "0001_0001"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("expected not found, got %v", err)
	}
}

func TestUpdateAndDeleteRejectMalformedPublicID(t *testing.T) {
	service, _ := NewService(&fakeRepository{space: "space"})
	if _, err := service.Update(context.Background(), "user", "13", UpdateInput{}); !errors.Is(err, ErrInvalidInput) {
		t.Fatalf("update malformed public ID error = %v", err)
	}
	if err := service.Delete(context.Background(), "user", "abc"); !errors.Is(err, ErrInvalidInput) {
		t.Fatalf("delete malformed public ID error = %v", err)
	}
}
