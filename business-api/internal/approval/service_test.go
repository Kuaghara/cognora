package approval

import (
	"context"
	"encoding/json"
	"testing"
	"time"
)

type fakeRepository struct {
	created Grant
	hash    string
	tool    string
	err     error
}

func (r *fakeRepository) Create(
	_ context.Context,
	_, _ string,
	grant Grant,
) error {
	r.created = grant
	return r.err
}

func (r *fakeRepository) Consume(
	_ context.Context,
	_, _, _ string,
	_ int,
	toolName, argsHash string,
	_ time.Time,
) error {
	r.tool = toolName
	r.hash = argsHash
	return r.err
}

func TestCreateFromPlanPreviewBindsExecutionArguments(t *testing.T) {
	repository := &fakeRepository{}
	service, err := NewService(repository)
	if err != nil {
		t.Fatal(err)
	}
	preview := []byte(`{"goal":"考研","draft":{"title":"周计划","startDate":"2026-11-23","endDate":"2026-11-29","tasks":[],"knowledgeTags":[]}}`)
	grant, err := service.CreateFromPreview(
		context.Background(),
		"USER00000000000000000000001",
		"SPACE0000000000000000000001",
		"CONV00000000000000000000001",
		"RUN000000000000000000000001",
		2,
		"plan_generate",
		preview,
		5*time.Minute,
	)
	if err != nil {
		t.Fatal(err)
	}
	if grant.ToolName != "plan_create" || grant.PublicID == "" {
		t.Fatalf("unexpected grant: %+v", grant)
	}
	var previewObject map[string]any
	if err := json.Unmarshal(preview, &previewObject); err != nil {
		t.Fatal(err)
	}
	expectedHash, err := HashArguments(map[string]any{"draft": previewObject["draft"]})
	if err != nil {
		t.Fatal(err)
	}
	if repository.created.ExecutionArgsHash != expectedHash {
		t.Fatalf("execution hash = %s, want %s", repository.created.ExecutionArgsHash, expectedHash)
	}
}

func TestConsumeHashesActualArguments(t *testing.T) {
	repository := &fakeRepository{}
	service, _ := NewService(repository)
	arguments := []byte(`{"planPublicId":"PLAN00000000000000000000001"}`)
	if err := service.Consume(
		context.Background(),
		"USER00000000000000000000001",
		"SPACE0000000000000000000001",
		"RUN000000000000000000000001",
		2,
		"plan_delete_confirm",
		arguments,
	); err != nil {
		t.Fatal(err)
	}
	var decoded any
	if err := json.Unmarshal(arguments, &decoded); err != nil {
		t.Fatal(err)
	}
	expectedHash, _ := HashArguments(decoded)
	if repository.tool != "plan_delete_confirm" || repository.hash != expectedHash {
		t.Fatalf("consume call = %q/%q", repository.tool, repository.hash)
	}
}

func TestCreateFromUnsupportedPreviewFailsClosed(t *testing.T) {
	service, _ := NewService(&fakeRepository{})
	if _, err := service.CreateFromPreview(
		context.Background(),
		"user",
		"space",
		"conversation",
		"run",
		1,
		"plan_query",
		[]byte(`{}`),
		time.Minute,
	); err != ErrUnsupportedTool {
		t.Fatalf("error = %v, want ErrUnsupportedTool", err)
	}
}
