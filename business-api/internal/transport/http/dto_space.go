package httptransport

import (
	"encoding/json"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/space"
)

type createSpaceReq struct {
	Name         string  `json:"name"`
	Description  string  `json:"description"`
	Goal         string  `json:"goal"`
	TemplateType string  `json:"templateType"`
	TargetDate   *string `json:"targetDate"`
}

type updateSpaceReq struct {
	Name            *string `json:"name"`
	Description     *string `json:"description"`
	Goal            *string `json:"goal"`
	TemplateType    *string `json:"templateType"`
	TargetDate      *string `json:"targetDate"`
	ClearTargetDate bool    `json:"clearTargetDate"`
}

type personaReq struct {
	AssistantName string `json:"assistantName"`
	AvatarKey     string `json:"avatarKey"`
	Bio           string `json:"bio"`
}

type workspaceReq struct {
	SecondaryFeatures []string `json:"secondaryFeatures"`
}

type featureDataReq struct {
	Payload json.RawMessage `json:"payload"`
}

type spaceDTO struct {
	ID           string  `json:"id"`
	Name         string  `json:"name"`
	Description  string  `json:"description"`
	Goal         string  `json:"goal"`
	TemplateType string  `json:"templateType"`
	TargetDate   *string `json:"targetDate"`
	IsActive     bool    `json:"isActive"`
	CreatedAt    string  `json:"createdAt"`
	UpdatedAt    string  `json:"updatedAt"`
}

type personaDTO struct {
	AssistantName string `json:"assistantName"`
	AvatarKey     string `json:"avatarKey"`
	Bio           string `json:"bio"`
	UpdatedAt     string `json:"updatedAt,omitempty"`
}

type workspaceDTO struct {
	PrimaryFeatures   []string `json:"primaryFeatures"`
	SecondaryFeatures []string `json:"secondaryFeatures"`
	UpdatedAt         string   `json:"updatedAt,omitempty"`
}

type featureDataDTO struct {
	FeatureCode string          `json:"featureCode"`
	Payload     json.RawMessage `json:"payload"`
	UpdatedAt   string          `json:"updatedAt,omitempty"`
}

type curatedDTO struct {
	ID        string   `json:"id"`
	SpaceID   string   `json:"spaceId"`
	Category  string   `json:"category"`
	Title     string   `json:"title"`
	Summary   string   `json:"summary,omitempty"`
	Content   string   `json:"content"`
	Tags      []string `json:"tags"`
	SortOrder int      `json:"sortOrder"`
	UpdatedAt string   `json:"updatedAt"`
}

func parseOptYMD(raw *string) (*time.Time, error) {
	if raw == nil || strings.TrimSpace(*raw) == "" {
		return nil, nil
	}
	t, err := parseYMD(*raw)
	if err != nil {
		return nil, err
	}
	return &t, nil
}

func toSpaceDTO(sp space.Space) spaceDTO {
	var td *string
	if sp.TargetDate != nil {
		v := sp.TargetDate.Format("2006-01-02")
		td = &v
	}
	return spaceDTO{
		ID:           sp.PublicID,
		Name:         sp.Name,
		Description:  sp.Description,
		Goal:         sp.Goal,
		TemplateType: sp.TemplateType,
		TargetDate:   td,
		IsActive:     sp.IsActive,
		CreatedAt:    fmtTime(sp.CreatedAt),
		UpdatedAt:    fmtTime(sp.UpdatedAt),
	}
}

func cachedSpaceDTO(c redis.UserSpaceCache) spaceDTO {
	var td *string
	if strings.TrimSpace(c.TargetDate) != "" {
		v := strings.TrimSpace(c.TargetDate)
		td = &v
	}
	return spaceDTO{
		ID:           c.SpacePublicID,
		Name:         c.Name,
		Description:  c.Description,
		Goal:         c.Goal,
		TemplateType: c.TemplateType,
		TargetDate:   td,
		IsActive:     true,
		CreatedAt:    c.CreatedAt,
		UpdatedAt:    c.UpdatedAt,
	}
}

func toPersonaDTO(p space.AssistantPersona) personaDTO {
	return personaDTO{
		AssistantName: p.AssistantName,
		AvatarKey:     p.AvatarKey,
		Bio:           p.Bio,
		UpdatedAt:     fmtTime(p.UpdatedAt),
	}
}

func toWorkspaceDTO(w space.WorkspaceConfig) workspaceDTO {
	return workspaceDTO{
		PrimaryFeatures:   nonNilStrs(w.PrimaryFeatures),
		SecondaryFeatures: nonNilStrs(w.SecondaryFeatures),
		UpdatedAt:         fmtTime(w.UpdatedAt),
	}
}

func toFeatureDataDTO(f space.FeatureData) featureDataDTO {
	return featureDataDTO{
		FeatureCode: f.FeatureCode,
		Payload:     f.Payload,
		UpdatedAt:   fmtTime(f.UpdatedAt),
	}
}

func toCuratedDTOs(items []space.CuratedItem) []curatedDTO {
	out := make([]curatedDTO, 0, len(items))
	for _, it := range items {
		out = append(out, curatedDTO{
			ID:        it.ID,
			SpaceID:   it.SpacePublic,
			Category:  it.Category,
			Title:     it.Title,
			Summary:   it.Summary,
			Content:   it.Content,
			Tags:      nonNilStrs(it.Tags),
			SortOrder: it.SortOrder,
			UpdatedAt: fmtTime(it.UpdatedAt),
		})
	}
	return out
}
