package space

import (
	"bytes"
	"encoding/json"
	"strings"
	"time"
)

var knownTemplates = map[string]struct{}{
	"考研":   {},
	"四六级":  {},
	"雅思托福": {},
	"自定义":  {},
	"公务员":  {},
	"教资":   {},
	"法考":   {},
	"医学":   {},
	"专升本":  {},
	"大学课程": {},
	"编程技能": {},
	"兴趣自习": {},
}

func normalizeTemplateType(raw, spaceName string) string {
	template := strings.TrimSpace(raw)
	if _, ok := knownTemplates[template]; ok {
		return template
	}

	name := strings.ToLower(strings.TrimSpace(spaceName))
	for _, candidate := range []string{"考研", "四六级", "雅思托福", "公务员", "教资", "法考", "医学", "专升本", "大学课程", "编程技能", "兴趣自习"} {
		if strings.Contains(name, strings.ToLower(candidate)) {
			return candidate
		}
	}
	if strings.Contains(name, "英语") || strings.Contains(name, "cet") {
		return "四六级"
	}
	return "自定义"
}

func defaultTemplateName(templateType string) string {
	switch templateType {
	case "考研":
		return "考研空间"
	case "四六级":
		return "四六级空间"
	case "雅思托福":
		return "雅思托福空间"
	case "公务员":
		return "公务员备考"
	case "教资":
		return "教资备考"
	case "法考":
		return "法考备考"
	case "医学":
		return "医学学习"
	case "专升本":
		return "专升本备考"
	case "大学课程":
		return "大学课程学习"
	case "编程技能":
		return "编程技能提升"
	case "兴趣自习":
		return "兴趣自习空间"
	default:
		return "我的学习空间"
	}
}

func normalizeDate(value *time.Time) *time.Time {
	if value == nil {
		return nil
	}
	normalized := time.Date(value.Year(), value.Month(), value.Day(), 0, 0, 0, 0, time.UTC)
	return &normalized
}

func cloneDate(value *time.Time) *time.Time {
	return normalizeDate(value)
}

func validateActorID(actorUserID string) (string, error) {
	actor := strings.TrimSpace(actorUserID)
	if actor == "" {
		return "", ErrInvalidActorID
	}
	return actor, nil
}

func validateSpaceID(spaceID string) (string, error) {
	id := strings.TrimSpace(spaceID)
	if id == "" {
		return "", ErrInvalidSpaceID
	}
	return id, nil
}

func prepareCreateInput(input CreateSpaceInput) (CreateSpaceInput, error) {
	templateType := normalizeTemplateType(input.TemplateType, input.Name)
	name := strings.TrimSpace(input.Name)
	if name == "" {
		name = defaultTemplateName(templateType)
	}
	if name == "" {
		return CreateSpaceInput{}, ErrInvalidSpaceInput
	}
	return CreateSpaceInput{
		Name:         name,
		Description:  strings.TrimSpace(input.Description),
		Goal:         strings.TrimSpace(input.Goal),
		TemplateType: templateType,
		TargetDate:   cloneDate(input.TargetDate),
	}, nil
}

func preparePersona(input UpdateAssistantPersonaInput) (UpdateAssistantPersonaInput, error) {
	persona := UpdateAssistantPersonaInput{
		AssistantName: strings.TrimSpace(input.AssistantName),
		AvatarKey:     strings.TrimSpace(input.AvatarKey),
		Bio:           strings.TrimSpace(input.Bio),
	}
	if persona.AssistantName == "" {
		return UpdateAssistantPersonaInput{}, ErrInvalidAssistantPersona
	}
	return persona, nil
}

func validatePayload(payload json.RawMessage) (json.RawMessage, error) {
	trimmed := bytes.TrimSpace(payload)
	if len(trimmed) == 0 || !json.Valid(trimmed) {
		return nil, ErrInvalidFeaturePayload
	}
	cloned := make(json.RawMessage, len(trimmed))
	copy(cloned, trimmed)
	return cloned, nil
}
