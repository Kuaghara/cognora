package recommendation

import (
	"context"
	"errors"
	"testing"
	"time"
)

type fakeRepository struct {
	space  string
	groups map[string]GenerateResult
	listed []Item
	err    error
}

func (r *fakeRepository) ResolveActiveSpaceID(context.Context, string) (string, error) {
	return r.space, r.err
}

func (r *fakeRepository) FindGroup(_ context.Context, _, keyHash, requestHash string) (GenerateResult, bool, error) {
	group, ok := r.groups[keyHash+"|"+requestHash]
	return group, ok, nil
}

func (r *fakeRepository) ClaimGroup(
	_ context.Context,
	_, keyHash, requestHash string,
	_ time.Time,
) (GenerateResult, bool, error) {
	group, ok := r.groups[keyHash+"|"+requestHash]
	return group, ok, r.err
}

func (r *fakeRepository) CompleteGroup(
	_ context.Context,
	_, _, groupID, keyHash, requestHash string,
	items []Item,
	result GenerateResult,
) (GenerateResult, error) {
	if r.err != nil {
		return GenerateResult{}, r.err
	}
	if r.groups == nil {
		r.groups = map[string]GenerateResult{}
	}
	r.groups[keyHash+"|"+requestHash] = result
	return result, nil
}

func (r *fakeRepository) ReleaseGroup(context.Context, string, string) error { return nil }

func (r *fakeRepository) SaveGroup(_ context.Context, _, _, groupID string, items []Item) (GenerateResult, error) {
	return GenerateResult{GroupID: groupID, Items: items}, nil
}

func (r *fakeRepository) List(context.Context, string, string) ([]Item, error) { return r.listed, nil }

func (r *fakeRepository) Delete(context.Context, string, string, string) error { return nil }

type fakeGenerator struct {
	items []Item
	err   error
}

func (g fakeGenerator) Generate(context.Context, GenerateRequest) ([]Item, error) {
	if g.err != nil {
		return nil, g.err
	}
	return g.items, nil
}

func item(i int) Item {
	return Item{Question: "q", AnswerText: "a", Reason: "r", Priority: 3, KnowledgeTags: []string{"tag"}}
}

func TestGenerateValidatesCountAndTags(t *testing.T) {
	repo := &fakeRepository{space: "space"}
	service, _ := NewService(repo, fakeGenerator{items: []Item{item(1)}})
	cases := []GenerateInput{
		{KnowledgeTags: []string{"tag"}, Count: 0},
		{KnowledgeTags: []string{"tag"}, Count: 6},
		{KnowledgeTags: nil, Count: 1},
		{KnowledgeTags: []string{" "}, Count: 1},
		{KnowledgeTags: []string{"tag"}, Count: 1, IdempotencyKey: " "},
	}
	for _, input := range cases {
		if _, err := service.Generate(context.Background(), "user", input); !errors.Is(err, ErrInvalidInput) {
			t.Fatalf("expected invalid input, got %v", err)
		}
	}
}

func TestGenerateRejectsBadModelResult(t *testing.T) {
	repo := &fakeRepository{space: "space"}
	service, _ := NewService(repo, fakeGenerator{items: []Item{{Question: "", AnswerText: "a"}}})
	_, err := service.Generate(context.Background(), "user", GenerateInput{KnowledgeTags: []string{"tag"}, Count: 1, IdempotencyKey: "key"})
	if !errors.Is(err, ErrInvalidInput) {
		t.Fatalf("expected invalid model result, got %v", err)
	}
}

func TestGenerateReturnsIdempotentGroup(t *testing.T) {
	key := "same-key"
	hash := HashKey(key)
	req := hashRequest([]string{"tag"}, 1, "AI")
	expected := GenerateResult{GroupID: "group", Items: []Item{item(1)}}
	repo := &fakeRepository{space: "space", groups: map[string]GenerateResult{hash + "|" + req: expected}}
	service, _ := NewService(repo, fakeGenerator{})
	got, err := service.Generate(context.Background(), "user", GenerateInput{KnowledgeTags: []string{"tag"}, Count: 1, IdempotencyKey: key})
	if err != nil {
		t.Fatal(err)
	}
	if got.GroupID != expected.GroupID {
		t.Fatalf("expected %s, got %s", expected.GroupID, got.GroupID)
	}
}

func TestGeneratorUnavailable(t *testing.T) {
	repo := &fakeRepository{space: "space"}
	service, _ := NewService(repo, fakeGenerator{err: errors.New("boom")})
	result, err := service.Generate(context.Background(), "user", GenerateInput{
		KnowledgeTags:  []string{"tag"},
		Count:          1,
		IdempotencyKey: "key",
	})
	if err != nil {
		t.Fatal(err)
	}
	if len(result.Items) != 1 || result.Items[0].Source != "RULE" {
		t.Fatalf("fallback result = %+v", result)
	}
}

func TestGenerateAssignsPublicIDs(t *testing.T) {
	repo := &fakeRepository{space: "space"}
	service, _ := NewService(repo, fakeGenerator{items: []Item{item(1), item(2)}})
	result, err := service.Generate(context.Background(), "user", GenerateInput{
		KnowledgeTags:  []string{"tag"},
		Count:          2,
		IdempotencyKey: "key",
	})
	if err != nil {
		t.Fatal(err)
	}
	if result.Items[0].PublicID == "" || result.Items[1].PublicID == "" {
		t.Fatal("generated recommendations must have public IDs")
	}
	if result.Items[0].PublicID == result.Items[1].PublicID {
		t.Fatal("generated recommendation public IDs must be unique")
	}
}
