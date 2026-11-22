package space

import (
	"context"
	"crypto/rand"
	"encoding/base32"
	"encoding/json"
	"errors"
	"fmt"
	"sort"
	"strings"
	"time"
)

const spaceIDAttempts = 3

// Service exposes learning-space operations. Every method takes actorUserID
// explicitly; callers must obtain it from authenticated middleware and must not
// pass a client-supplied user identifier.
type Service interface {
	ListSpaces(ctx context.Context, actorUserID string) ([]Space, error)
	GetCurrentSpace(ctx context.Context, actorUserID string) (Space, error)
	CreateAndActivate(ctx context.Context, actorUserID string, input CreateSpaceInput) (Space, error)
	UpdateSpace(ctx context.Context, actorUserID, spaceID string, input UpdateSpaceInput) (Space, error)
	SoftDeleteSpace(ctx context.Context, actorUserID, spaceID string) error
	ActivateSpace(ctx context.Context, actorUserID, spaceID string) (Space, error)

	GetAssistantPersona(ctx context.Context, actorUserID, spaceID string) (AssistantPersona, error)
	UpdateAssistantPersona(
		ctx context.Context,
		actorUserID string,
		spaceID string,
		input UpdateAssistantPersonaInput,
	) (AssistantPersona, error)

	GetWorkspaceConfig(ctx context.Context, actorUserID, spaceID string) (WorkspaceConfig, error)
	UpdateWorkspaceConfig(
		ctx context.Context,
		actorUserID string,
		spaceID string,
		secondaryFeatures []string,
	) (WorkspaceConfig, error)

	GetFeatureData(ctx context.Context, actorUserID, spaceID, featureCode string) (FeatureData, error)
	PutFeatureData(
		ctx context.Context,
		actorUserID string,
		spaceID string,
		featureCode string,
		payload json.RawMessage,
	) (FeatureData, error)
	DeleteFeatureData(ctx context.Context, actorUserID, spaceID, featureCode string) error
	ListCuratedContent(
		ctx context.Context,
		actorUserID string,
		spaceID string,
	) ([]CuratedContent, error)
}

// Option customizes deterministic service behavior for tests.
type Option func(*service)

// WithClock overrides the service clock.
func WithClock(now func() time.Time) Option {
	return func(s *service) {
		if now != nil {
			s.now = now
		}
	}
}

// WithIDGenerator overrides opaque space ID generation.
func WithIDGenerator(generate func() (string, error)) Option {
	return func(s *service) {
		if generate != nil {
			s.newID = generate
		}
	}
}

type service struct {
	repository Repository
	now        func() time.Time
	newID      func() (string, error)
}

// NewService creates a space service with an explicit repository dependency.
func NewService(repository Repository, options ...Option) (Service, error) {
	if repository == nil {
		return nil, errors.New("space repository is required")
	}
	svc := &service{
		repository: repository,
		now:        func() time.Time { return time.Now().UTC() },
		newID:      randomSpaceID,
	}
	for _, option := range options {
		if option != nil {
			option(svc)
		}
	}
	return svc, nil
}

func (s *service) ListSpaces(ctx context.Context, actorUserID string) ([]Space, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return nil, err
	}
	spaces, err := s.repository.ListSpaces(ctx, actor)
	if err != nil {
		return nil, err
	}

	result := make([]Space, 0, len(spaces))
	for _, item := range spaces {
		if item.UserID != actor || item.IsDeleted {
			continue
		}
		result = append(result, cloneSpace(item))
	}
	sort.SliceStable(result, func(i, j int) bool {
		if result[i].UpdatedAt.Equal(result[j].UpdatedAt) {
			return result[i].ID < result[j].ID
		}
		return result[i].UpdatedAt.After(result[j].UpdatedAt)
	})
	return result, nil
}

func (s *service) GetCurrentSpace(ctx context.Context, actorUserID string) (Space, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return Space{}, err
	}
	item, err := s.repository.GetCurrentSpace(ctx, actor)
	if err != nil {
		return Space{}, err
	}
	if item.UserID != actor || item.IsDeleted || !item.IsActive {
		return Space{}, ErrNoActiveSpace
	}
	return cloneSpace(item), nil
}

func (s *service) CreateAndActivate(
	ctx context.Context,
	actorUserID string,
	input CreateSpaceInput,
) (Space, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return Space{}, err
	}
	normalized, err := prepareCreateInput(input)
	if err != nil {
		return Space{}, err
	}

	now := s.now().UTC()
	for attempt := 0; attempt < spaceIDAttempts; attempt++ {
		id, idErr := s.newID()
		if idErr != nil {
			return Space{}, fmt.Errorf("generate space id: %w", idErr)
		}
		id = strings.TrimSpace(id)
		if id == "" {
			return Space{}, errors.New("space id generator returned an empty id")
		}

		item := Space{
			ID:           id,
			UserID:       actor,
			Name:         normalized.Name,
			Description:  normalized.Description,
			Goal:         normalized.Goal,
			TemplateType: normalized.TemplateType,
			TargetDate:   cloneDate(normalized.TargetDate),
			IsActive:     true,
			CreatedAt:    now,
			UpdatedAt:    now,
		}
		created, createErr := s.repository.CreateAndActivateSpace(ctx, actor, item)
		if errors.Is(createErr, ErrSpaceConflict) {
			continue
		}
		if createErr != nil {
			return Space{}, createErr
		}
		return cloneSpace(created), nil
	}
	return Space{}, ErrSpaceConflict
}

func (s *service) UpdateSpace(
	ctx context.Context,
	actorUserID string,
	spaceID string,
	input UpdateSpaceInput,
) (Space, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return Space{}, err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return Space{}, err
	}
	if input.TargetDate != nil && input.ClearTargetDate {
		return Space{}, ErrInvalidSpaceInput
	}
	hasUpdate := input.Name != nil || input.Description != nil || input.Goal != nil ||
		input.TemplateType != nil || input.TargetDate != nil || input.ClearTargetDate
	if !hasUpdate {
		return Space{}, ErrInvalidSpaceInput
	}

	item, err := s.getOwnedSpace(ctx, actor, id)
	if err != nil {
		return Space{}, err
	}
	if input.Name != nil {
		name := strings.TrimSpace(*input.Name)
		if name == "" {
			return Space{}, ErrInvalidSpaceInput
		}
		item.Name = name
	}
	if input.Description != nil {
		item.Description = strings.TrimSpace(*input.Description)
	}
	if input.Goal != nil {
		item.Goal = strings.TrimSpace(*input.Goal)
	}
	if input.TemplateType != nil {
		item.TemplateType = normalizeTemplateType(*input.TemplateType, item.Name)
	}
	if input.ClearTargetDate {
		item.TargetDate = nil
	}
	if input.TargetDate != nil {
		item.TargetDate = cloneDate(input.TargetDate)
	}
	item.UpdatedAt = s.now().UTC()

	updated, err := s.repository.UpdateSpace(ctx, actor, item)
	if err != nil {
		return Space{}, err
	}
	return cloneSpace(updated), nil
}

func (s *service) SoftDeleteSpace(ctx context.Context, actorUserID, spaceID string) error {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return err
	}
	if _, err := s.getOwnedSpace(ctx, actor, id); err != nil {
		return err
	}
	return s.repository.SoftDeleteSpace(ctx, actor, id, s.now().UTC())
}

func (s *service) ActivateSpace(
	ctx context.Context,
	actorUserID string,
	spaceID string,
) (Space, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return Space{}, err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return Space{}, err
	}
	if _, err := s.getOwnedSpace(ctx, actor, id); err != nil {
		return Space{}, err
	}
	activated, err := s.repository.ActivateSpace(ctx, actor, id, s.now().UTC())
	if err != nil {
		return Space{}, err
	}
	return cloneSpace(activated), nil
}

func (s *service) GetAssistantPersona(
	ctx context.Context,
	actorUserID string,
	spaceID string,
) (AssistantPersona, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return AssistantPersona{}, err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return AssistantPersona{}, err
	}
	if _, err := s.getOwnedSpace(ctx, actor, id); err != nil {
		return AssistantPersona{}, err
	}

	persona, err := s.repository.GetAssistantPersona(ctx, actor, id)
	if errors.Is(err, ErrAssistantPersonaNotFound) {
		return AssistantPersona{
			UserID:        actor,
			SpaceID:       id,
			AssistantName: DefaultAssistantName,
		}, nil
	}
	if err != nil {
		return AssistantPersona{}, err
	}
	return persona, nil
}

func (s *service) UpdateAssistantPersona(
	ctx context.Context,
	actorUserID string,
	spaceID string,
	input UpdateAssistantPersonaInput,
) (AssistantPersona, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return AssistantPersona{}, err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return AssistantPersona{}, err
	}
	if _, err := s.getOwnedSpace(ctx, actor, id); err != nil {
		return AssistantPersona{}, err
	}
	normalized, err := preparePersona(input)
	if err != nil {
		return AssistantPersona{}, err
	}
	persona := AssistantPersona{
		UserID:        actor,
		SpaceID:       id,
		AssistantName: normalized.AssistantName,
		AvatarKey:     normalized.AvatarKey,
		Bio:           normalized.Bio,
		UpdatedAt:     s.now().UTC(),
	}
	if err := s.repository.UpsertAssistantPersona(ctx, actor, persona); err != nil {
		return AssistantPersona{}, err
	}
	return persona, nil
}

func (s *service) GetWorkspaceConfig(
	ctx context.Context,
	actorUserID string,
	spaceID string,
) (WorkspaceConfig, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	item, err := s.getOwnedSpace(ctx, actor, id)
	if err != nil {
		return WorkspaceConfig{}, err
	}

	config, err := s.repository.GetWorkspaceConfig(ctx, actor, id)
	if errors.Is(err, ErrWorkspaceConfigNotFound) {
		return WorkspaceConfig{
			UserID:            actor,
			SpaceID:           id,
			SecondaryFeatures: DefaultSecondaryFeatures(item.TemplateType),
		}, nil
	}
	if err != nil {
		return WorkspaceConfig{}, err
	}
	normalized, err := NormalizeFeatureCodes(config.SecondaryFeatures)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	if len(normalized) == 0 {
		normalized = DefaultSecondaryFeatures(item.TemplateType)
	}
	config.SecondaryFeatures = normalized
	return config, nil
}

func (s *service) UpdateWorkspaceConfig(
	ctx context.Context,
	actorUserID string,
	spaceID string,
	secondaryFeatures []string,
) (WorkspaceConfig, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	item, err := s.getOwnedSpace(ctx, actor, id)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	normalized, err := NormalizeFeatureCodes(secondaryFeatures)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	if len(normalized) == 0 {
		normalized = DefaultSecondaryFeatures(item.TemplateType)
	}
	config := WorkspaceConfig{
		UserID:            actor,
		SpaceID:           id,
		SecondaryFeatures: normalized,
		UpdatedAt:         s.now().UTC(),
	}
	if err := s.repository.UpsertWorkspaceConfig(ctx, actor, config); err != nil {
		return WorkspaceConfig{}, err
	}
	return config, nil
}

func (s *service) GetFeatureData(
	ctx context.Context,
	actorUserID string,
	spaceID string,
	featureCode string,
) (FeatureData, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return FeatureData{}, err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return FeatureData{}, err
	}
	code, err := NormalizeFeatureDataCode(featureCode)
	if err != nil {
		return FeatureData{}, err
	}
	if _, err := s.getOwnedSpace(ctx, actor, id); err != nil {
		return FeatureData{}, err
	}
	return s.repository.GetFeatureData(ctx, actor, id, code)
}

func (s *service) PutFeatureData(
	ctx context.Context,
	actorUserID string,
	spaceID string,
	featureCode string,
	payload json.RawMessage,
) (FeatureData, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return FeatureData{}, err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return FeatureData{}, err
	}
	code, err := NormalizeFeatureDataCode(featureCode)
	if err != nil {
		return FeatureData{}, err
	}
	if _, err := s.getOwnedSpace(ctx, actor, id); err != nil {
		return FeatureData{}, err
	}
	normalizedPayload, err := validatePayload(payload)
	if err != nil {
		return FeatureData{}, err
	}
	item := FeatureData{
		UserID:      actor,
		SpaceID:     id,
		FeatureCode: code,
		Payload:     normalizedPayload,
		UpdatedAt:   s.now().UTC(),
	}
	return s.repository.PutFeatureData(ctx, actor, item, MaxFeatureDataEntries)
}

func (s *service) DeleteFeatureData(
	ctx context.Context,
	actorUserID string,
	spaceID string,
	featureCode string,
) error {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return err
	}
	code, err := NormalizeFeatureDataCode(featureCode)
	if err != nil {
		return err
	}
	if _, err := s.getOwnedSpace(ctx, actor, id); err != nil {
		return err
	}
	return s.repository.DeleteFeatureData(ctx, actor, id, code)
}

func (s *service) ListCuratedContent(
	ctx context.Context,
	actorUserID string,
	spaceID string,
) ([]CuratedContent, error) {
	actor, err := validateActorID(actorUserID)
	if err != nil {
		return nil, err
	}
	id, err := validateSpaceID(spaceID)
	if err != nil {
		return nil, err
	}
	if _, err := s.getOwnedSpace(ctx, actor, id); err != nil {
		return nil, err
	}
	return s.repository.ListCuratedContent(ctx, actor, id)
}

func (s *service) getOwnedSpace(ctx context.Context, actorUserID, spaceID string) (Space, error) {
	item, err := s.repository.GetSpace(ctx, actorUserID, spaceID)
	if err != nil {
		return Space{}, err
	}
	if item.UserID != actorUserID || item.IsDeleted {
		return Space{}, ErrSpaceNotFound
	}
	return cloneSpace(item), nil
}

func cloneSpace(item Space) Space {
	item.TargetDate = cloneDate(item.TargetDate)
	return item
}

var spaceIDEncoding = base32.NewEncoding("0123456789ABCDEFGHJKMNPQRSTVWXYZ").WithPadding(base32.NoPadding)

func randomSpaceID() (string, error) {
	var value [16]byte
	if _, err := rand.Read(value[:]); err != nil {
		return "", err
	}
	// 16 bytes encode to exactly the 26 ASCII characters allowed by the
	// learning_spaces.public_id schema.
	return spaceIDEncoding.EncodeToString(value[:]), nil
}
