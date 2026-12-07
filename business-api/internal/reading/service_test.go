package reading

import (
	"context"
	"errors"
	"testing"
	"time"
)

type fakeRepository struct {
	material     Material
	sections     []Section
	progress     float64
	synced       bool
	savedSection Section
	savedPercent float64
	syncErr      error
}

func (f *fakeRepository) SyncCuratedMaterials(context.Context, string, string) error {
	f.synced = true
	return f.syncErr
}

func (f *fakeRepository) ListMaterials(context.Context, string, string) ([]Material, error) {
	return []Material{f.material}, nil
}

func (f *fakeRepository) ListMaterialsPage(
	_ context.Context,
	_, _ string,
	page, size int,
) (MaterialPage, error) {
	items := []Material{f.material}
	total := len(items)
	start := (page - 1) * size
	if start > total {
		start = total
	}
	end := start + size
	if end > total {
		end = total
	}
	return MaterialPage{
		Items:   items[start:end],
		Page:    page,
		Size:    size,
		Total:   total,
		HasNext: end < total,
	}, nil
}
func (f *fakeRepository) GetSections(
	context.Context,
	string,
	string,
	string,
) (Material, []Section, float64, error) {
	return f.material, append([]Section(nil), f.sections...), f.progress, nil
}

func (f *fakeRepository) SaveProgress(
	_ context.Context,
	_, _, _ string,
	section Section,
	percent float64,
) (Material, error) {
	f.savedSection = section
	f.savedPercent = percent
	updated := f.material
	updated.ProgressPercent = percent
	return updated, nil
}

func readingFixture() *fakeRepository {
	now := time.Date(2026, 11, 22, 10, 0, 0, 0, time.UTC)
	return &fakeRepository{
		material: Material{
			PublicID:    deterministicPublicID("material:test"),
			Title:       "大学",
			SourceType:  SourceOfficial,
			ParseStatus: StatusReady,
			Version:     1,
			UpdatedAt:   now,
		},
		sections: []Section{
			{PublicID: deterministicPublicID("section:0"), Index: 0, PageNo: 1, Title: "经", Text: "大学之道，在明明德。", Anchor: "sec_001:p1:0-9"},
			{PublicID: deterministicPublicID("section:1"), Index: 1, PageNo: 2, Title: "传", Text: "所谓治国必先齐其家者。", Anchor: "sec_002:p2:0-11"},
		},
		progress: 32,
	}
}

func TestReadingServiceMaterializesAndPagesSections(t *testing.T) {
	repository := readingFixture()
	service, err := NewService(repository)
	if err != nil {
		t.Fatal(err)
	}
	items, err := service.ListMaterials(context.Background(), "user", "space")
	if err != nil {
		t.Fatal(err)
	}
	if !repository.synced || len(items) != 1 || items[0].Title != "大学" {
		t.Fatalf("items = %#v, synced = %v", items, repository.synced)
	}
	content, err := service.GetContent(
		context.Background(),
		"user",
		"space",
		repository.material.PublicID,
		"sec_002:p2:0-11",
		nil,
	)
	if err != nil {
		t.Fatal(err)
	}
	if content.Previous == nil || content.Previous.Index != 0 ||
		content.Current.Index != 1 || content.Next != nil ||
		content.Progress != 32 {
		t.Fatalf("content = %#v", content)
	}
}

func TestReadingServiceBuildsTrustedReaderContext(t *testing.T) {
	repository := readingFixture()
	service, _ := NewService(repository)
	readerContext, err := service.GetReaderContext(
		context.Background(),
		"user",
		"space",
		repository.material.PublicID,
		repository.sections[1].Anchor,
		"治国",
	)
	if err != nil {
		t.Fatal(err)
	}
	if readerContext.SelectedText != "治国" ||
		readerContext.PreviousText != repository.sections[0].Text ||
		readerContext.NextText != "" {
		t.Fatalf("reader context = %#v", readerContext)
	}
	if _, err := service.GetReaderContext(
		context.Background(),
		"user",
		"space",
		repository.material.PublicID,
		repository.sections[1].Anchor,
		"不在正文中",
	); !errors.Is(err, ErrSelectionMismatch) {
		t.Fatalf("selection error = %v", err)
	}
}

func TestReadingServiceSavesProgress(t *testing.T) {
	repository := readingFixture()
	service, _ := NewService(repository)
	material, err := service.SaveProgress(
		context.Background(),
		"user",
		"space",
		repository.material.PublicID,
		ProgressInput{Anchor: repository.sections[0].Anchor, Percent: 75},
	)
	if err != nil {
		t.Fatal(err)
	}
	if material.ProgressPercent != 75 ||
		repository.savedSection.PublicID != repository.sections[0].PublicID ||
		repository.savedPercent != 75 {
		t.Fatalf("material = %#v, saved = %#v/%v", material, repository.savedSection, repository.savedPercent)
	}
}
