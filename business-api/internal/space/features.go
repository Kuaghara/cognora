package space

import (
	"fmt"
	"sort"
	"strings"
)

const (
	FeaturePhotoSolve                = "photo_solve"
	FeatureReciteImageCheck          = "recite_image_check"
	FeatureWrongbookQuick            = "wrongbook_quick"
	FeaturePostgradPastExamCheckin   = "postgrad_past_exam_checkin"
	FeaturePostgradMajorProgress     = "postgrad_major_progress"
	FeaturePostgradSchoolCard        = "postgrad_school_card"
	FeaturePostgradPoliticsChecklist = "postgrad_politics_checklist"
	FeatureCetVocabChallenge         = "cet_vocab_challenge"
	FeatureCetListeningTimer         = "cet_listening_timer"
	FeatureCetWritingTemplates       = "cet_writing_templates"
	FeatureCetReadingTimer           = "cet_reading_timer"
	FeatureCommonPomodoro            = "common_pomodoro"
	FeatureCommonStudyCalendar       = "common_study_calendar"
	FeatureCommonResourceList        = "common_resource_list"
)

var secondaryFeatureAliases = map[string]string{
	"voice_recognition": FeatureWrongbookQuick,
	"more_placeholder":  FeatureCommonResourceList,
}

var secondaryFeatureCodes = map[string]struct{}{
	FeaturePhotoSolve:                {},
	FeatureReciteImageCheck:          {},
	FeatureWrongbookQuick:            {},
	FeaturePostgradPastExamCheckin:   {},
	FeaturePostgradMajorProgress:     {},
	FeaturePostgradSchoolCard:        {},
	FeaturePostgradPoliticsChecklist: {},
	FeatureCetVocabChallenge:         {},
	FeatureCetListeningTimer:         {},
	FeatureCetWritingTemplates:       {},
	FeatureCetReadingTimer:           {},
	FeatureCommonPomodoro:            {},
	FeatureCommonStudyCalendar:       {},
	FeatureCommonResourceList:        {},
}

var featureDataCodes = map[string]struct{}{
	FeatureCommonResourceList:        {},
	FeatureCetWritingTemplates:       {},
	FeaturePostgradSchoolCard:        {},
	FeaturePostgradPastExamCheckin:   {},
	FeaturePostgradPoliticsChecklist: {},
}

// SupportedFeatureCodes returns the approved secondary-feature allowlist.
func SupportedFeatureCodes() []string {
	return sortedCodes(secondaryFeatureCodes)
}

// SupportedFeatureDataCodes returns the allowlist for the generic feature-data
// persistence endpoints.
func SupportedFeatureDataCodes() []string {
	return sortedCodes(featureDataCodes)
}

// NormalizeFeatureCodes trims input, applies compatibility aliases, de-duplicates
// while preserving order, and enforces the 24-item workspace limit. The raw list
// is bounded before filtering so repeated or unknown input cannot bypass the cap.
func NormalizeFeatureCodes(raw []string) ([]string, error) {
	if len(raw) > MaxSecondaryFeatures {
		return nil, fmt.Errorf(
			"%w: got %d, max %d",
			ErrTooManyFeatures,
			len(raw),
			MaxSecondaryFeatures,
		)
	}

	normalized := make([]string, 0, len(raw))
	seen := make(map[string]struct{}, len(raw))
	for _, candidate := range raw {
		code := strings.ToLower(strings.TrimSpace(candidate))
		if code == "" {
			continue
		}
		if alias, ok := secondaryFeatureAliases[code]; ok {
			code = alias
		}
		if _, ok := secondaryFeatureCodes[code]; !ok {
			return nil, fmt.Errorf("%w: %q", ErrInvalidFeatureCode, candidate)
		}
		if _, exists := seen[code]; exists {
			continue
		}
		seen[code] = struct{}{}
		normalized = append(normalized, code)
	}
	return normalized, nil
}

// NormalizeFeatureDataCode applies compatibility aliases and the smaller
// persistence allowlist used by the generic feature-data endpoints.
func NormalizeFeatureDataCode(raw string) (string, error) {
	code := strings.ToLower(strings.TrimSpace(raw))
	if alias, ok := secondaryFeatureAliases[code]; ok {
		code = alias
	}
	if _, ok := featureDataCodes[code]; !ok {
		return "", fmt.Errorf("%w: %q", ErrInvalidFeatureCode, raw)
	}
	return code, nil
}

// PrimaryFeatures returns the fixed core workspace capabilities.
func PrimaryFeatures() []string {
	return []string{
		FeaturePhotoSolve,
		FeatureReciteImageCheck,
		FeatureWrongbookQuick,
	}
}

// DefaultSecondaryFeatures returns the existing preset defaults for a template.
// Callers receive a new slice and cannot mutate package state.
func DefaultSecondaryFeatures(templateType string) []string {
	switch normalizeTemplateType(templateType, "") {
	case "考研":
		return []string{
			FeaturePhotoSolve,
			FeatureWrongbookQuick,
			FeaturePostgradPastExamCheckin,
			FeaturePostgradMajorProgress,
		}
	case "四六级":
		return []string{
			FeatureCetVocabChallenge,
			FeatureCetListeningTimer,
			FeatureCetWritingTemplates,
			FeatureCetReadingTimer,
		}
	default:
		return []string{
			FeaturePhotoSolve,
			FeatureReciteImageCheck,
			FeatureWrongbookQuick,
			FeatureCommonResourceList,
		}
	}
}

func sortedCodes(codes map[string]struct{}) []string {
	result := make([]string, 0, len(codes))
	for code := range codes {
		result = append(result, code)
	}
	sort.Strings(result)
	return result
}
