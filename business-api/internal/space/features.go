package space

import (
	"bytes"
	"encoding/json"
	"fmt"
	"strings"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

const (
	featPhotoSolve       = "photo_solve"
	featReciteCheck      = "recite_image_check"
	featWrongbookQuick   = "wrongbook_quick"
	featPostgradExam     = "postgrad_past_exam_checkin"
	featPostgradMajor    = "postgrad_major_progress"
	featPostgradSchool   = "postgrad_school_card"
	featPostgradPolitics = "postgrad_politics_checklist"
	featCetVocab         = "cet_vocab_challenge"
	featCetListen        = "cet_listening_timer"
	featCetWrite         = "cet_writing_templates"
	featCetRead          = "cet_reading_timer"
	featCommonPomodoro   = "common_pomodoro"
	featCommonCalendar   = "common_study_calendar"
	featCommonResources  = "common_resource_list"
)

var featureAliases = map[string]string{
	"voice_recognition": featWrongbookQuick,
	"more_placeholder":  featCommonResources,
}

var allowedSecondary = map[string]bool{
	featPhotoSolve:       true,
	featReciteCheck:      true,
	featWrongbookQuick:   true,
	featPostgradExam:     true,
	featPostgradMajor:    true,
	featPostgradSchool:   true,
	featPostgradPolitics: true,
	featCetVocab:         true,
	featCetListen:        true,
	featCetWrite:         true,
	featCetRead:          true,
	featCommonPomodoro:   true,
	featCommonCalendar:   true,
	featCommonResources:  true,
}

var allowedFeatureData = map[string]bool{
	featCommonResources:  true,
	featCetWrite:         true,
	featPostgradSchool:   true,
	featPostgradExam:     true,
	featPostgradPolitics: true,
}

var templateDefs = []struct {
	category    string
	template    string
	defaultName string
}{
	{category: "考试", template: "考研", defaultName: "考研空间"},
	{category: "考试", template: "专升本", defaultName: "专升本备考"},
	{category: "课程", template: "大学课程", defaultName: "大学课程学习"},
	{category: "语言", template: "四六级", defaultName: "四六级空间"},
	{category: "语言", template: "雅思托福", defaultName: "雅思托福空间"},
	{category: "职业认证", template: "公务员", defaultName: "公务员备考"},
	{category: "职业认证", template: "教资", defaultName: "教资备考"},
	{category: "职业认证", template: "法考", defaultName: "法考备考"},
	{category: "职业认证", template: "医学", defaultName: "医学学习"},
	{category: "技能", template: "编程技能", defaultName: "编程技能提升"},
	{category: "兴趣", template: "兴趣自习", defaultName: "兴趣自习空间"},
	{category: "自定义", template: "自定义", defaultName: "我的学习空间"},
}

// PrimaryFeatures 返回固定主功能集合。
func PrimaryFeatures() []string {
	return []string{featPhotoSolve, featReciteCheck, featWrongbookQuick}
}

// DefaultSecondaryFeatures 返回指定教育模板的默认副功能列表。
func DefaultSecondaryFeatures(templateType string) []string {
	switch NormalizeTemplate(templateType, "") {
	case "考研":
		return []string{featPhotoSolve, featWrongbookQuick, featPostgradExam, featPostgradMajor}
	case "四六级":
		return []string{featCetVocab, featCetListen, featCetWrite, featCetRead}
	default:
		return []string{featPhotoSolve, featReciteCheck, featWrongbookQuick, featCommonResources}
	}
}

// TemplateCatalog 返回公开的服务端中文教育模板目录。
func TemplateCatalog() []TemplateInfo {
	out := make([]TemplateInfo, 0, len(templateDefs))
	for _, item := range templateDefs {
		out = append(out, TemplateInfo{
			Category:                 item.category,
			TemplateType:             item.template,
			Name:                     item.template,
			DefaultName:              item.defaultName,
			DefaultSecondaryFeatures: DefaultSecondaryFeatures(item.template),
		})
	}
	return out
}

// NormalizeTemplate 规范化模板名称；未识别时按空间名推断，否则回退「自定义」。
func NormalizeTemplate(raw, spaceName string) string {
	tpl := strings.TrimSpace(raw)
	for _, def := range templateDefs {
		if def.template == tpl {
			return tpl
		}
	}
	lowerName := strings.ToLower(strings.TrimSpace(spaceName))
	for _, def := range templateDefs {
		if def.template != "自定义" && strings.Contains(lowerName, strings.ToLower(def.template)) {
			return def.template
		}
	}
	if strings.Contains(lowerName, "英语") || strings.Contains(lowerName, "cet") {
		return "四六级"
	}
	return "自定义"
}

// DefaultTemplateName 返回模板对应的默认中文空间名称。
func DefaultTemplateName(tpl string) string {
	for _, def := range templateDefs {
		if def.template == tpl {
			return def.defaultName
		}
	}
	return "我的学习空间"
}

// NormalizeFeatureCodes 执行去空、历史别名兼容、白名单校验、去重与 24 项上限检查。
func NormalizeFeatureCodes(raw []string) ([]string, error) {
	if len(raw) > MaxSecondaryFeatures {
		return nil, apperr.Invalid(fmt.Sprintf("副功能数量不能超过 %d 项", MaxSecondaryFeatures))
	}
	out := make([]string, 0, len(raw))
	seen := make(map[string]bool, len(raw))
	for _, item := range raw {
		code := strings.ToLower(strings.TrimSpace(item))
		if code == "" {
			continue
		}
		if alias, ok := featureAliases[code]; ok {
			code = alias
		}
		if !allowedSecondary[code] {
			return nil, apperr.Invalid(fmt.Sprintf("不支持的功能标识: %s", item))
		}
		if !seen[code] {
			seen[code] = true
			out = append(out, code)
		}
	}
	return out, nil
}

// NormalizeFeatureDataCode 校验 P2 小功能数据透传接口允许的 featureCode。
func NormalizeFeatureDataCode(raw string) (string, error) {
	code := strings.ToLower(strings.TrimSpace(raw))
	if alias, ok := featureAliases[code]; ok {
		code = alias
	}
	if !allowedFeatureData[code] {
		return "", apperr.Invalid(fmt.Sprintf("不支持的小功能数据标识: %s", raw))
	}
	return code, nil
}

func normalizeJSONPayload(payload json.RawMessage) (json.RawMessage, error) {
	trimmed := bytes.TrimSpace(payload)
	if len(trimmed) == 0 || !json.Valid(trimmed) {
		return nil, apperr.Invalid("小功能数据必须是合法 JSON")
	}
	return append(json.RawMessage(nil), trimmed...), nil
}
