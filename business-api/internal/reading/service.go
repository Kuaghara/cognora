// Package reading owns read-only material navigation and durable progress.
package reading

import (
	"context"
	"errors"
	"strings"
	"time"
	"unicode/utf8"
)

const (
	SourceOfficial = "OFFICIAL"
	StatusReady    = "READY"
	MaxSectionText = 200_000
)

var (
	ErrInvalidInput      = errors.New("invalid reading input")
	ErrMaterialNotFound  = errors.New("reading material not found")
	ErrSectionNotFound   = errors.New("reading section not found")
	ErrSelectionMismatch = errors.New("selected text does not belong to the section")
)

type Material struct {
	PublicID        string
	Title           string
	Summary         string
	SourceType      string
	ParseStatus     string
	Version         int
	ProgressPercent float64
	UpdatedAt       time.Time
}

type Section struct {
	PublicID string
	Index    int
	PageNo   int
	Title    string
	Text     string
	Anchor   string
}

type Content struct {
	Material Material
	Previous *Section
	Current  Section
	Next     *Section
	Progress float64
}

type ReaderContext struct {
	Material     Material
	PreviousText string
	SelectedText string
	NextText     string
	Anchor       string
}

type ProgressInput struct {
	Anchor  string
	Percent float64
}

type MaterialPage struct {
	Items   []Material
	Page    int
	Size    int
	Total   int
	HasNext bool
}

type Service interface {
	ListMaterials(ctx context.Context, actorUserID, spaceID string) ([]Material, error)
	ListMaterialsPage(ctx context.Context, actorUserID, spaceID string, page, size int) (MaterialPage, error)
	GetContent(
		ctx context.Context,
		actorUserID, spaceID, materialPublicID, anchor string,
		sectionIndex *int,
	) (Content, error)
	GetReaderContext(
		ctx context.Context,
		actorUserID, spaceID, materialPublicID, anchor, selectedText string,
	) (ReaderContext, error)
	SaveProgress(
		ctx context.Context,
		actorUserID, spaceID, materialPublicID string,
		input ProgressInput,
	) (Material, error)
}

type repository interface {
	SyncCuratedMaterials(ctx context.Context, actorUserID, spaceID string) error
	ListMaterials(ctx context.Context, actorUserID, spaceID string) ([]Material, error)
	ListMaterialsPage(ctx context.Context, actorUserID, spaceID string, page, size int) (MaterialPage, error)
	GetSections(
		ctx context.Context,
		actorUserID, spaceID, materialPublicID string,
	) (Material, []Section, float64, error)
	SaveProgress(
		ctx context.Context,
		actorUserID, spaceID, materialPublicID string,
		section Section,
		percent float64,
	) (Material, error)
}

type service struct {
	repository repository
}

func NewService(repository repository) (Service, error) {
	if repository == nil {
		return nil, errors.New("reading repository is required")
	}
	return &service{repository: repository}, nil
}

func (s *service) ListMaterials(
	ctx context.Context,
	actorUserID, spaceID string,
) ([]Material, error) {
	if err := validScope(actorUserID, spaceID); err != nil {
		return nil, err
	}
	if err := s.repository.SyncCuratedMaterials(ctx, actorUserID, spaceID); err != nil {
		return nil, err
	}
	items, err := s.repository.ListMaterials(ctx, actorUserID, spaceID)
	if err != nil {
		return nil, err
	}
	return append([]Material(nil), items...), nil
}

func (s *service) ListMaterialsPage(
	ctx context.Context,
	actorUserID, spaceID string,
	page, size int,
) (MaterialPage, error) {
	if err := validScope(actorUserID, spaceID); err != nil {
		return MaterialPage{}, err
	}
	if page < 1 {
		page = 1
	}
	if size < 1 || size > 100 {
		size = 20
	}
	if err := s.repository.SyncCuratedMaterials(ctx, actorUserID, spaceID); err != nil {
		return MaterialPage{}, err
	}
	return s.repository.ListMaterialsPage(ctx, actorUserID, spaceID, page, size)
}

func (s *service) GetContent(
	ctx context.Context,
	actorUserID, spaceID, materialPublicID, anchor string,
	sectionIndex *int,
) (Content, error) {
	if err := validScope(actorUserID, spaceID); err != nil {
		return Content{}, err
	}
	materialPublicID = strings.TrimSpace(materialPublicID)
	if !validPublicID(materialPublicID) {
		return Content{}, ErrMaterialNotFound
	}
	material, sections, progress, err := s.repository.GetSections(
		ctx,
		actorUserID,
		spaceID,
		materialPublicID,
	)
	if err != nil {
		return Content{}, err
	}
	index := -1
	if value := strings.TrimSpace(anchor); value != "" {
		for position := range sections {
			if sections[position].Anchor == value {
				index = position
				break
			}
		}
	} else if sectionIndex != nil {
		index = *sectionIndex
	}
	if index < 0 || index >= len(sections) {
		return Content{}, ErrSectionNotFound
	}
	result := Content{
		Material: material,
		Current:  sections[index],
		Progress: progress,
	}
	if index > 0 {
		previous := sections[index-1]
		result.Previous = &previous
	}
	if index+1 < len(sections) {
		next := sections[index+1]
		result.Next = &next
	}
	return result, nil
}

func (s *service) GetReaderContext(
	ctx context.Context,
	actorUserID, spaceID, materialPublicID, anchor, selectedText string,
) (ReaderContext, error) {
	selectedText = strings.TrimSpace(selectedText)
	if selectedText == "" || utf8.RuneCountInString(selectedText) > 20_000 {
		return ReaderContext{}, ErrInvalidInput
	}
	content, err := s.GetContent(
		ctx,
		actorUserID,
		spaceID,
		materialPublicID,
		anchor,
		nil,
	)
	if err != nil {
		return ReaderContext{}, err
	}
	if !strings.Contains(content.Current.Text, selectedText) {
		return ReaderContext{}, ErrSelectionMismatch
	}
	result := ReaderContext{
		Material:     content.Material,
		SelectedText: selectedText,
		Anchor:       content.Current.Anchor,
	}
	if content.Previous != nil {
		result.PreviousText = content.Previous.Text
	}
	if content.Next != nil {
		result.NextText = content.Next.Text
	}
	return result, nil
}

func (s *service) SaveProgress(
	ctx context.Context,
	actorUserID, spaceID, materialPublicID string,
	input ProgressInput,
) (Material, error) {
	if err := validScope(actorUserID, spaceID); err != nil {
		return Material{}, err
	}
	if input.Percent < 0 || input.Percent > 100 {
		return Material{}, ErrInvalidInput
	}
	content, err := s.GetContent(
		ctx,
		actorUserID,
		spaceID,
		materialPublicID,
		input.Anchor,
		nil,
	)
	if err != nil {
		return Material{}, err
	}
	return s.repository.SaveProgress(
		ctx,
		actorUserID,
		spaceID,
		materialPublicID,
		content.Current,
		input.Percent,
	)
}

func validScope(actorUserID, spaceID string) error {
	if strings.TrimSpace(actorUserID) == "" || strings.TrimSpace(spaceID) == "" {
		return ErrInvalidInput
	}
	return nil
}

func validPublicID(value string) bool {
	if len(value) != 26 {
		return false
	}
	for _, r := range value {
		if !strings.ContainsRune("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567", r) {
			return false
		}
	}
	return true
}
