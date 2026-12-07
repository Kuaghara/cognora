package wrongbook

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"unicode/utf8"

	"github.com/Kuaghara/complection/business-api/internal/util"
)

type Service struct {
	repository Repository
}

func NewService(repository Repository) (*Service, error) {
	if repository == nil {
		return nil, errors.New("wrong-book repository is required")
	}
	return &Service{repository: repository}, nil
}

func (s *Service) List(ctx context.Context, actorUserID string, options ListOptions) (ListPage, error) {
	actor := strings.TrimSpace(actorUserID)
	if actor == "" {
		return ListPage{}, ErrInvalidActor
	}
	options.Offset = max(options.Offset, 0)
	if options.Limit <= 0 {
		options.Limit = DefaultListLimit
	}
	options.Limit = min(options.Limit, MaxListLimit)
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return ListPage{}, err
	}
	items, err := s.repository.List(ctx, actor, spaceID, options)
	if err != nil {
		return ListPage{}, err
	}
	hasMore := len(items) > options.Limit
	if hasMore {
		items = items[:options.Limit]
	}
	return ListPage{Items: items, Offset: options.Offset, Limit: options.Limit, HasMore: hasMore}, nil
}

func (s *Service) Add(ctx context.Context, actorUserID string, input AddInput) (Entry, error) {
	actor := strings.TrimSpace(actorUserID)
	if actor == "" {
		return Entry{}, ErrInvalidActor
	}
	input.ItemID = strings.TrimSpace(input.ItemID)
	input.KnowledgeTag = strings.TrimSpace(input.KnowledgeTag)
	input.SourceRecordID = strings.TrimSpace(input.SourceRecordID)
	input.QuestionText = strings.TrimSpace(input.QuestionText)
	input.WrongAnswer = strings.TrimSpace(input.WrongAnswer)
	input.CorrectAnswer = strings.TrimSpace(input.CorrectAnswer)
	input.Note = strings.TrimSpace(input.Note)
	if input.KnowledgeTag == "" {
		input.KnowledgeTag = DefaultKnowledgeTag
	}
	if input.ItemID == "" || input.SourceRecordID == "" {
		return Entry{}, ErrInvalidInput
	}
	if input.Source != SourcePhoto && input.Source != SourceRecite {
		return Entry{}, ErrInvalidInput
	}
	if input.Priority == 0 {
		input.Priority = 3
	}
	if !validAddInput(input) {
		return Entry{}, ErrInvalidInput
	}
	return s.addNormalized(ctx, actor, input)
}

func (s *Service) AddManual(
	ctx context.Context,
	actorUserID string,
	input AddManualInput,
) (Entry, error) {
	actor := strings.TrimSpace(actorUserID)
	if actor == "" {
		return Entry{}, ErrInvalidActor
	}
	input.KnowledgeTag = strings.TrimSpace(input.KnowledgeTag)
	input.QuestionText = strings.TrimSpace(input.QuestionText)
	input.WrongAnswer = strings.TrimSpace(input.WrongAnswer)
	input.CorrectAnswer = strings.TrimSpace(input.CorrectAnswer)
	if input.KnowledgeTag == "" {
		input.KnowledgeTag = DefaultKnowledgeTag
	}
	if input.QuestionText == "" {
		return Entry{}, ErrInvalidInput
	}
	itemSeed, err := util.NewPublicID()
	if err != nil {
		return Entry{}, fmt.Errorf("generate manual wrong-book item ID: %w", err)
	}
	itemID := "manual_" + itemSeed
	addInput := AddInput{
		ItemID:         itemID,
		KnowledgeTag:   input.KnowledgeTag,
		Source:         SourceManual,
		SourceRecordID: itemID,
		QuestionText:   input.QuestionText,
		WrongAnswer:    input.WrongAnswer,
		CorrectAnswer:  input.CorrectAnswer,
		Priority:       input.Priority,
	}
	if addInput.Priority == 0 {
		addInput.Priority = 3
	}
	if !validAddInput(addInput) {
		return Entry{}, ErrInvalidInput
	}
	return s.addNormalized(ctx, actor, addInput)
}

func (s *Service) addNormalized(ctx context.Context, actor string, input AddInput) (Entry, error) {
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return Entry{}, err
	}
	created, err := s.repository.AddOrIncrement(ctx, actor, spaceID, Entry{
		UserID: actor, SpaceID: spaceID, ItemID: input.ItemID,
		KnowledgeTag: input.KnowledgeTag, Source: input.Source,
		SourceRecordID: input.SourceRecordID, Priority: input.Priority,
		QuestionText: input.QuestionText, WrongAnswer: input.WrongAnswer,
		CorrectAnswer: input.CorrectAnswer, Note: input.Note,
	})
	if err != nil {
		return Entry{}, err
	}
	return created, nil
}

func validAddInput(input AddInput) bool {
	if input.Priority < MinPriority || input.Priority > MaxPriority {
		return false
	}
	return utf8.RuneCountInString(input.ItemID) <= 128 &&
		utf8.RuneCountInString(input.KnowledgeTag) > 0 &&
		utf8.RuneCountInString(input.KnowledgeTag) <= 128 &&
		utf8.RuneCountInString(input.SourceRecordID) <= 128 &&
		utf8.RuneCountInString(input.QuestionText) <= 100_000 &&
		utf8.RuneCountInString(input.WrongAnswer) <= 100_000 &&
		utf8.RuneCountInString(input.CorrectAnswer) <= 100_000 &&
		utf8.RuneCountInString(input.Note) <= 2_000
}

func (s *Service) Update(ctx context.Context, actorUserID, publicID string, input UpdateInput) (Entry, error) {
	actor := strings.TrimSpace(actorUserID)
	publicID = strings.TrimSpace(publicID)
	if actor == "" {
		return Entry{}, ErrInvalidActor
	}
	if !validPublicID(publicID) {
		return Entry{}, ErrInvalidInput
	}
	if input.KnowledgeTag != nil {
		tag := strings.TrimSpace(*input.KnowledgeTag)
		if tag == "" || utf8.RuneCountInString(tag) > 128 {
			return Entry{}, ErrInvalidInput
		}
		input.KnowledgeTag = &tag
	}
	if input.Priority != nil && (*input.Priority < MinPriority || *input.Priority > MaxPriority) {
		return Entry{}, ErrInvalidInput
	}
	if input.Note != nil {
		note := strings.TrimSpace(*input.Note)
		if utf8.RuneCountInString(note) > 2_000 {
			return Entry{}, ErrInvalidInput
		}
		input.Note = &note
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return Entry{}, err
	}
	current, err := s.repository.Get(ctx, actor, spaceID, publicID)
	if err != nil {
		return Entry{}, err
	}
	if input.KnowledgeTag != nil {
		current.KnowledgeTag = *input.KnowledgeTag
	}
	if input.Priority != nil {
		current.Priority = *input.Priority
	}
	if input.Note != nil {
		current.Note = *input.Note
	}
	return s.repository.Update(ctx, actor, spaceID, current)
}

func (s *Service) Delete(ctx context.Context, actorUserID, publicID string) error {
	actor := strings.TrimSpace(actorUserID)
	publicID = strings.TrimSpace(publicID)
	if actor == "" {
		return ErrInvalidActor
	}
	if !validPublicID(publicID) {
		return ErrInvalidInput
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return err
	}
	return s.repository.SoftDelete(ctx, actor, spaceID, publicID)
}

func (s *Service) CorrectQuestionBySource(
	ctx context.Context,
	actorUserID string,
	sourceRecordID string,
	correctedText string,
) (bool, error) {
	actor := strings.TrimSpace(actorUserID)
	sourceRecordID = strings.TrimSpace(sourceRecordID)
	correctedText = strings.TrimSpace(correctedText)
	if actor == "" {
		return false, ErrInvalidActor
	}
	if sourceRecordID == "" || correctedText == "" ||
		utf8.RuneCountInString(sourceRecordID) > 128 ||
		utf8.RuneCountInString(correctedText) > 100_000 {
		return false, ErrInvalidInput
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return false, err
	}
	return s.repository.CorrectQuestionBySource(
		ctx,
		actor,
		spaceID,
		sourceRecordID,
		correctedText,
	)
}

func (s *Service) KnowledgeTags(ctx context.Context, actorUserID string) ([]KnowledgeTag, error) {
	actor := strings.TrimSpace(actorUserID)
	if actor == "" {
		return nil, ErrInvalidActor
	}
	return s.repository.ListKnowledgeTags(ctx, actor)
}
