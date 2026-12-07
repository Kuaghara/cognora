package space

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

// GetPersona 读取空间助教人设；未单独配置时返回默认值。
func (s *Service) GetPersona(
	ctx context.Context,
	actorPublicID, spacePublicID string,
) (AssistantPersona, error) {
	res, err := s.ResolveSpace(ctx, actorPublicID, spacePublicID)
	if err != nil {
		return AssistantPersona{}, err
	}
	p, found, err := s.repo.GetPersona(ctx, res.UserID, res.SpaceID)
	if err != nil {
		return AssistantPersona{}, err
	}
	if !found {
		return defaultPersona(res.UserID, res.SpaceID), nil
	}
	return p, nil
}

// UpdatePersona 更新助教人设并主动失效 Redis user_space 热缓存。
func (s *Service) UpdatePersona(
	ctx context.Context,
	actorPublicID, spacePublicID string,
	in PersonaInput,
) (AssistantPersona, error) {
	name := strings.TrimSpace(in.AssistantName)
	if name == "" {
		return AssistantPersona{}, apperr.Invalid("助教名称不能为空")
	}
	if utf8.RuneCountInString(name) > MaxPersonaName {
		return AssistantPersona{}, apperr.Invalid("助教名称不能超过 64 个字符")
	}
	avatar := strings.TrimSpace(in.AvatarKey)
	if avatar == "" {
		avatar = DefaultAssistantAvatar
	}
	if utf8.RuneCountInString(avatar) > MaxAvatarRunes {
		return AssistantPersona{}, apperr.Invalid("助教头像标识不能超过 64 个字符")
	}
	bio := strings.TrimSpace(in.Bio)
	if utf8.RuneCountInString(bio) > MaxBioRunes {
		return AssistantPersona{}, apperr.Invalid("助教简介不能超过 500 个字符")
	}
	res, err := s.ResolveSpace(ctx, actorPublicID, spacePublicID)
	if err != nil {
		return AssistantPersona{}, err
	}
	item := AssistantPersona{
		UserID:        res.UserID,
		SpaceID:       res.SpaceID,
		AssistantName: name,
		AvatarKey:     avatar,
		Bio:           bio,
		UpdatedAt:     s.clock.Now().UTC(),
	}
	if err := s.repo.UpsertPersona(ctx, item); err != nil {
		return AssistantPersona{}, err
	}
	s.invalidateCache(ctx, res.UserPublicID)
	return item, nil
}

// GetWorkspaceConfig 读取工作区副功能配置；未配置时返回模板默认集合。
func (s *Service) GetWorkspaceConfig(
	ctx context.Context,
	actorPublicID, spacePublicID string,
) (WorkspaceConfig, error) {
	res, err := s.ResolveSpace(ctx, actorPublicID, spacePublicID)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	features, updatedAt, found, err := s.repo.GetWorkspace(ctx, res.UserID, res.SpaceID)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	if !found {
		features = DefaultSecondaryFeatures(res.TemplateType)
	}
	return WorkspaceConfig{
		PrimaryFeatures:   PrimaryFeatures(),
		SecondaryFeatures: features,
		UpdatedAt:         updatedAt,
	}, nil
}

// UpdateWorkspaceConfig 规范化并保存工作区副功能列表（白名单 <= 24 项）。
func (s *Service) UpdateWorkspaceConfig(
	ctx context.Context,
	actorPublicID, spacePublicID string,
	rawFeatures []string,
) (WorkspaceConfig, error) {
	clean, err := NormalizeFeatureCodes(rawFeatures)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	res, err := s.ResolveSpace(ctx, actorPublicID, spacePublicID)
	if err != nil {
		return WorkspaceConfig{}, err
	}
	now := s.clock.Now().UTC()
	if err := s.repo.UpsertWorkspace(ctx, res.UserID, res.SpaceID, clean, now); err != nil {
		return WorkspaceConfig{}, err
	}
	return WorkspaceConfig{
		PrimaryFeatures:   PrimaryFeatures(),
		SecondaryFeatures: clean,
		UpdatedAt:         now,
	}, nil
}

// GetFeatureData 读取空间小功能 JSON 槽数据。
func (s *Service) GetFeatureData(
	ctx context.Context,
	actorPublicID, spacePublicID, featureCode string,
) (FeatureData, error) {
	code, err := NormalizeFeatureDataCode(featureCode)
	if err != nil {
		return FeatureData{}, err
	}
	res, err := s.ResolveSpace(ctx, actorPublicID, spacePublicID)
	if err != nil {
		return FeatureData{}, err
	}
	item, err := s.repo.GetFeatureData(ctx, res.UserID, res.SpaceID, code)
	if errors.Is(err, apperr.ErrNotFound) {
		return FeatureData{}, ErrFeatureNotFound
	}
	return item, err
}

// PutFeatureData 写入或覆盖空间小功能 JSON 槽数据，并受空间条目数上限保护。
func (s *Service) PutFeatureData(
	ctx context.Context,
	actorPublicID, spacePublicID, featureCode string,
	payload json.RawMessage,
) (FeatureData, error) {
	code, err := NormalizeFeatureDataCode(featureCode)
	if err != nil {
		return FeatureData{}, err
	}
	clean, err := normalizeJSONPayload(payload)
	if err != nil {
		return FeatureData{}, err
	}
	res, err := s.ResolveSpace(ctx, actorPublicID, spacePublicID)
	if err != nil {
		return FeatureData{}, err
	}
	now := s.clock.Now().UTC()
	err = s.runTx(ctx, func(txCtx context.Context) error {
		_, getErr := s.repo.GetFeatureData(txCtx, res.UserID, res.SpaceID, code)
		if errors.Is(getErr, apperr.ErrNotFound) {
			count, cErr := s.repo.CountFeatureData(txCtx, res.UserID, res.SpaceID)
			if cErr != nil {
				return cErr
			}
			if count >= MaxFeatureEntries {
				return apperr.Invalid("当前空间小功能数据条目已达上限")
			}
		} else if getErr != nil {
			return getErr
		}
		return s.repo.UpsertFeatureData(txCtx, res.UserID, res.SpaceID, code, clean, now)
	})
	if err != nil {
		return FeatureData{}, err
	}
	return FeatureData{FeatureCode: code, Payload: clean, UpdatedAt: now}, nil
}

// DeleteFeatureData 删除空间小功能 JSON 槽数据。
func (s *Service) DeleteFeatureData(
	ctx context.Context,
	actorPublicID, spacePublicID, featureCode string,
) error {
	code, err := NormalizeFeatureDataCode(featureCode)
	if err != nil {
		return err
	}
	res, err := s.ResolveSpace(ctx, actorPublicID, spacePublicID)
	if err != nil {
		return err
	}
	return s.repo.DeleteFeatureData(ctx, res.UserID, res.SpaceID, code)
}

// ListCuratedContent 返回当前空间精选资料；若为空且非「自定义」模板则回退同用户同模板空间。
func (s *Service) ListCuratedContent(
	ctx context.Context,
	actorPublicID, spacePublicID string,
) ([]CuratedItem, error) {
	res, err := s.ResolveSpace(ctx, actorPublicID, spacePublicID)
	if err != nil {
		return nil, err
	}
	items, err := s.repo.ListCurated(ctx, res.SpaceID, res.SpacePublicID)
	if err != nil {
		return nil, err
	}
	if len(items) > 0 || res.TemplateType == "自定义" {
		return items, nil
	}
	return s.repo.ListCuratedFallback(ctx, res.UserID, res.TemplateType, res.SpacePublicID)
}

func defaultPersona(userID, spaceID uint64) AssistantPersona {
	return AssistantPersona{
		UserID:        userID,
		SpaceID:       spaceID,
		AssistantName: DefaultAssistantName,
		AvatarKey:     DefaultAssistantAvatar,
	}
}
