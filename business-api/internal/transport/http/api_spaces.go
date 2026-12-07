package httptransport

import (
	"encoding/json"
	"net/http"
	"strings"

	"github.com/Kuaghara/complection/business-api/internal/space"
)

type createSpaceRequest struct {
	Name         string   `json:"name"`
	Description  string   `json:"description"`
	Goal         string   `json:"goal"`
	TemplateType string   `json:"templateType"`
	TargetDate   *apiDate `json:"targetDate"`
}

type updateSpaceRequest struct {
	Name            *string  `json:"name"`
	Description     *string  `json:"description"`
	Goal            *string  `json:"goal"`
	TemplateType    *string  `json:"templateType"`
	TargetDate      *apiDate `json:"targetDate"`
	ClearTargetDate bool     `json:"clearTargetDate"`
}

type updateAssistantPersonaRequest struct {
	AssistantName string `json:"assistantName"`
	AvatarKey     string `json:"avatarKey"`
	Bio           string `json:"bio"`
}

type updateWorkspaceConfigRequest struct {
	SecondaryFeatures *[]string `json:"secondaryFeatures"`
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

type assistantPersonaDTO struct {
	AssistantName string `json:"assistantName"`
	AvatarKey     string `json:"avatarKey"`
	Bio           string `json:"bio"`
	UpdatedAt     string `json:"updatedAt,omitempty"`
}

type workspaceConfigDTO struct {
	PrimaryFeatures   []string `json:"primaryFeatures"`
	SecondaryFeatures []string `json:"secondaryFeatures"`
	UpdatedAt         string   `json:"updatedAt,omitempty"`
}

type featureDataDTO struct {
	FeatureCode string          `json:"featureCode"`
	Payload     json.RawMessage `json:"payload"`
	UpdatedAt   string          `json:"updatedAt,omitempty"`
}

type curatedContentDTO struct {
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

type spaceTemplateDTO struct {
	Category                 string   `json:"category"`
	TemplateType             string   `json:"templateType"`
	Name                     string   `json:"name"`
	DefaultName              string   `json:"defaultName"`
	DefaultSecondaryFeatures []string `json:"defaultSecondaryFeatures"`
}

func (a *API) handleListTemplates(w http.ResponseWriter, r *http.Request) {
	apiWriteSuccess(w, r, apiTemplateCatalog())
}

func (a *API) handleCuratedContent(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	items, err := a.spaces.ListCuratedContent(r.Context(), actor, spaceID)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	result := make([]curatedContentDTO, 0, len(items))
	for _, item := range items {
		result = append(result, curatedContentDTO{
			ID:        item.ID,
			SpaceID:   item.SpaceID,
			Category:  item.Category,
			Title:     item.Title,
			Summary:   item.Summary,
			Content:   item.Content,
			Tags:      apiNonNilStrings(item.Tags),
			SortOrder: item.SortOrder,
			UpdatedAt: apiFormatTime(item.UpdatedAt),
		})
	}
	apiWriteSuccess(w, r, result)
}

func (a *API) handleListSpaces(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	items, err := a.spaces.ListSpaces(r.Context(), actor)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	data := make([]spaceDTO, 0, len(items))
	for _, item := range items {
		data = append(data, toSpaceDTO(item))
	}
	apiWriteSuccess(w, r, data)
}

func (a *API) handleCurrentSpace(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	item, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toSpaceDTO(item))
}

func (a *API) handleCreateSpace(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload createSpaceRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	item, err := a.spaces.CreateAndActivate(r.Context(), actor, space.CreateSpaceInput{
		Name:         payload.Name,
		Description:  payload.Description,
		Goal:         payload.Goal,
		TemplateType: payload.TemplateType,
		TargetDate:   payload.TargetDate.TimePointer(),
	})
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toSpaceDTO(item))
}

func (a *API) handleUpdateSpace(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload updateSpaceRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if payload.TargetDate != nil && payload.ClearTargetDate {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	if payload.Name == nil &&
		payload.Description == nil &&
		payload.Goal == nil &&
		payload.TemplateType == nil &&
		payload.TargetDate == nil &&
		!payload.ClearTargetDate {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	item, err := a.spaces.UpdateSpace(r.Context(), actor, spaceID, space.UpdateSpaceInput{
		Name:            payload.Name,
		Description:     payload.Description,
		Goal:            payload.Goal,
		TemplateType:    payload.TemplateType,
		TargetDate:      payload.TargetDate.TimePointer(),
		ClearTargetDate: payload.ClearTargetDate,
	})
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toSpaceDTO(item))
}

func (a *API) handleDeleteSpace(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	if err := a.spaces.SoftDeleteSpace(r.Context(), actor, spaceID); err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]bool{"deleted": true})
}

func (a *API) handleActivateSpace(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	item, err := a.spaces.ActivateSpace(r.Context(), actor, spaceID)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toSpaceDTO(item))
}

func (a *API) handleClearSpaceCountdown(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	item, err := a.spaces.UpdateSpace(r.Context(), actor, spaceID, space.UpdateSpaceInput{
		ClearTargetDate: true,
	})
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toSpaceDTO(item))
}

func (a *API) handleGetAssistantPersona(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	persona, err := a.spaces.GetAssistantPersona(r.Context(), actor, spaceID)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toAssistantPersonaDTO(persona))
}

func (a *API) handleUpdateAssistantPersona(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload updateAssistantPersonaRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if !apiRequireStrings(payload.AssistantName) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	persona, err := a.spaces.UpdateAssistantPersona(
		r.Context(),
		actor,
		spaceID,
		space.UpdateAssistantPersonaInput{
			AssistantName: payload.AssistantName,
			AvatarKey:     payload.AvatarKey,
			Bio:           payload.Bio,
		},
	)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toAssistantPersonaDTO(persona))
}

func (a *API) handleGetWorkspaceConfig(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	config, err := a.spaces.GetWorkspaceConfig(r.Context(), actor, spaceID)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toWorkspaceConfigDTO(config))
}

func (a *API) handleUpdateWorkspaceConfig(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload updateWorkspaceConfigRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if payload.SecondaryFeatures == nil {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	config, err := a.spaces.UpdateWorkspaceConfig(r.Context(), actor, spaceID, *payload.SecondaryFeatures)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toWorkspaceConfigDTO(config))
}

func (a *API) handleGetFeatureData(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	featureCode, err := apiPathValue(r, "featureCode")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	item, err := a.spaces.GetFeatureData(r.Context(), actor, spaceID, featureCode)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toFeatureDataDTO(item))
}

func (a *API) handlePutFeatureData(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	featureCode, err := apiPathValue(r, "featureCode")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	payload, err := apiReadJSONValue(w, r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	item, err := a.spaces.PutFeatureData(r.Context(), actor, spaceID, featureCode, payload)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toFeatureDataDTO(item))
}

func (a *API) handleDeleteFeatureData(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	spaceID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	featureCode, err := apiPathValue(r, "featureCode")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	if err := a.spaces.DeleteFeatureData(r.Context(), actor, spaceID, featureCode); err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]bool{"deleted": true})
}

func apiPathValue(r *http.Request, name string) (string, error) {
	value := strings.TrimSpace(r.PathValue(name))
	if value == "" {
		return "", errInvalidRequest
	}
	return value, nil
}

func toSpaceDTO(item space.Space) spaceDTO {
	return spaceDTO{
		ID:           item.ID,
		Name:         item.Name,
		Description:  item.Description,
		Goal:         item.Goal,
		TemplateType: item.TemplateType,
		TargetDate:   apiFormatDate(item.TargetDate),
		IsActive:     item.IsActive,
		CreatedAt:    apiFormatTime(item.CreatedAt),
		UpdatedAt:    apiFormatTime(item.UpdatedAt),
	}
}

func toAssistantPersonaDTO(item space.AssistantPersona) assistantPersonaDTO {
	return assistantPersonaDTO{
		AssistantName: item.AssistantName,
		AvatarKey:     item.AvatarKey,
		Bio:           item.Bio,
		UpdatedAt:     apiFormatTime(item.UpdatedAt),
	}
}

func toWorkspaceConfigDTO(item space.WorkspaceConfig) workspaceConfigDTO {
	features := item.SecondaryFeatures
	if features == nil {
		features = []string{}
	}
	return workspaceConfigDTO{
		PrimaryFeatures:   space.PrimaryFeatures(),
		SecondaryFeatures: features,
		UpdatedAt:         apiFormatTime(item.UpdatedAt),
	}
}

func toFeatureDataDTO(item space.FeatureData) featureDataDTO {
	return featureDataDTO{
		FeatureCode: item.FeatureCode,
		Payload:     json.RawMessage(item.Payload),
		UpdatedAt:   apiFormatTime(item.UpdatedAt),
	}
}

func apiTemplateCatalog() []spaceTemplateDTO {
	items := []struct {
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
	result := make([]spaceTemplateDTO, 0, len(items))
	for _, item := range items {
		result = append(result, spaceTemplateDTO{
			Category:                 item.category,
			TemplateType:             item.template,
			Name:                     item.template,
			DefaultName:              item.defaultName,
			DefaultSecondaryFeatures: space.DefaultSecondaryFeatures(item.template),
		})
	}
	return result
}
