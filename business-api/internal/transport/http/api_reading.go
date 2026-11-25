package httptransport

import (
	"errors"
	"net/http"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Kuaghara/complection/business-api/internal/ai"
	"github.com/Kuaghara/complection/business-api/internal/reading"
	"github.com/Kuaghara/complection/business-api/internal/util"
)

const apiCodeQuickSessionExpired = 4097

type quickReaderChatRequest struct {
	QuickSessionID  string `json:"quickSessionId"`
	ClientRequestID string `json:"clientRequestId"`
	SelectedText    string `json:"selectedText"`
	Anchor          string `json:"anchor"`
	Action          string `json:"action"`
	ContextBefore   string `json:"contextBefore"`
	ContextAfter    string `json:"contextAfter"`
	Question        string `json:"question"`
}

type saveQuickReaderConversationRequest struct {
	Title *string `json:"title"`
}

type featureTextRequest struct {
	Scene   string `json:"scene"`
	Prompt  string `json:"prompt"`
	Context string `json:"context"`
}

type readingMaterialDTO struct {
	ID              string  `json:"id"`
	Title           string  `json:"title"`
	Summary         string  `json:"summary"`
	SourceType      string  `json:"sourceType"`
	ParseStatus     string  `json:"parseStatus"`
	Version         int     `json:"version"`
	ProgressPercent float64 `json:"progressPercent"`
	UpdatedAt       string  `json:"updatedAt"`
}

type readingMaterialPageDTO struct {
	Items   []readingMaterialDTO `json:"items"`
	Page    int                  `json:"page"`
	Size    int                  `json:"size"`
	Total   int                  `json:"total"`
	HasNext bool                 `json:"hasNext"`
}
type readingSectionDTO struct {
	ID     string `json:"id"`
	Index  int    `json:"index"`
	PageNo int    `json:"pageNo"`
	Title  string `json:"title"`
	Text   string `json:"text"`
	Anchor string `json:"anchor"`
}

type readingContentDTO struct {
	Material readingMaterialDTO `json:"material"`
	Previous *readingSectionDTO `json:"previous,omitempty"`
	Current  readingSectionDTO  `json:"current"`
	Next     *readingSectionDTO `json:"next,omitempty"`
	Progress float64            `json:"progress"`
}

type readingProgressRequest struct {
	Anchor  string  `json:"anchor"`
	Percent float64 `json:"percent"`
}

func (a *API) mountReadingRoutes(mux *http.ServeMux) {
	if a.reading != nil {
		mux.HandleFunc("/api/reading/materials", apiMethods(apiMethod{
			method:  http.MethodGet,
			handler: a.requireBearer(a.handleListReadingMaterials),
		}))
		mux.HandleFunc("/api/reading/official-materials", apiMethods(apiMethod{
			method:  http.MethodGet,
			handler: a.requireBearer(a.handleListReadingMaterials),
		}))
		mux.HandleFunc("/api/reading/materials/{id}", apiMethods(apiMethod{
			method:  http.MethodGet,
			handler: a.requireBearer(a.handleGetReadingMaterial),
		}))
		mux.HandleFunc("/api/reading/materials/{id}/content", apiMethods(apiMethod{
			method:  http.MethodGet,
			handler: a.requireBearer(a.handleGetReadingContent),
		}))
		mux.HandleFunc("/api/reading/materials/{id}/progress", apiMethods(apiMethod{
			method:  http.MethodPut,
			handler: a.requireBearer(a.idempotent(a.handleSaveReadingProgress)),
		}))
	}
	if a.assistant == nil {
		return
	}
	if a.reading != nil {
		mux.HandleFunc("/api/reading/materials/{id}/quick-ai/stream", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handleQuickReaderChat),
		}))
	}
	mux.HandleFunc("/api/reading/quick-ai/{quickSessionId}/save-to-assistant", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: a.requireBearer(a.idempotent(a.handleSaveQuickReaderConversation)),
	}))
	mux.HandleFunc("/api/ai/feature-text/stream", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: a.requireBearer(a.handleFeatureTextStream),
	}))
}

func (a *API) handleListReadingMaterials(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	currentSpace, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	page, size := parseReadingPage(r)
	paged, err := a.reading.ListMaterialsPage(r.Context(), actor, currentSpace.ID, page, size)
	if err != nil {
		apiWriteReadingError(w, r, err)
		return
	}
	items := make([]readingMaterialDTO, 0, len(paged.Items))
	for _, item := range paged.Items {
		items = append(items, toReadingMaterialDTO(item))
	}
	apiWriteSuccess(w, r, readingMaterialPageDTO{
		Items:   items,
		Page:    paged.Page,
		Size:    paged.Size,
		Total:   paged.Total,
		HasNext: paged.HasNext,
	})
}

func parseReadingPage(r *http.Request) (int, int) {
	page := 1
	size := 20
	if parsed, err := strconv.Atoi(strings.TrimSpace(r.URL.Query().Get("page"))); err == nil && parsed > 0 {
		page = parsed
	}
	if parsed, err := strconv.Atoi(strings.TrimSpace(r.URL.Query().Get("size"))); err == nil && parsed > 0 {
		size = parsed
	}
	if size > 100 {
		size = 100
	}
	return page, size
}
func (a *API) handleGetReadingMaterial(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	currentSpace, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	materialID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteReadingError(w, r, err)
		return
	}
	zero := 0
	content, err := a.reading.GetContent(
		r.Context(),
		actor,
		currentSpace.ID,
		materialID,
		"",
		&zero,
	)
	if err != nil {
		apiWriteReadingError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toReadingMaterialDTO(content.Material))
}

func (a *API) handleGetReadingContent(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	currentSpace, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	materialID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteReadingError(w, r, err)
		return
	}
	anchor := strings.TrimSpace(r.URL.Query().Get("anchor"))
	var sectionIndex *int
	if raw := strings.TrimSpace(r.URL.Query().Get("sectionIndex")); raw != "" {
		value, parseErr := apiOptionalQueryInt(r, "sectionIndex")
		if parseErr != nil {
			apiWriteReadingError(w, r, parseErr)
			return
		}
		sectionIndex = &value
	}
	content, err := a.reading.GetContent(
		r.Context(),
		actor,
		currentSpace.ID,
		materialID,
		anchor,
		sectionIndex,
	)
	if err != nil {
		apiWriteReadingError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toReadingContentDTO(content))
}

func (a *API) handleSaveReadingProgress(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	currentSpace, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	materialID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteReadingError(w, r, err)
		return
	}
	var payload readingProgressRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	material, err := a.reading.SaveProgress(
		r.Context(),
		actor,
		currentSpace.ID,
		materialID,
		reading.ProgressInput{
			Anchor:  strings.TrimSpace(payload.Anchor),
			Percent: payload.Percent,
		},
	)
	if err != nil {
		apiWriteReadingError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toReadingMaterialDTO(material))
}

func (a *API) handleSaveQuickReaderConversation(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	currentSpace, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	quickSessionID, err := apiPathValue(r, "quickSessionId")
	if err != nil || !validQuickReaderSessionID(quickSessionID) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	var payload saveQuickReaderConversationRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	title := ""
	if payload.Title != nil {
		title = strings.TrimSpace(*payload.Title)
		if utf8.RuneCountInString(title) > 255 {
			apiWriteError(w, r, errInvalidRequest)
			return
		}
	}
	lease, err := ai.NewRunLease(
		actor,
		currentSpace.ID,
		quickSessionID,
		nil,
		a.runLeaseTTL,
	)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	conversation, err := a.assistant.SaveQuickReaderConversation(
		r.Context(),
		ai.SaveQuickReaderConversationRequest{
			RequestID:      apiServiceRequestID(r),
			QuickSessionID: quickSessionID,
			SpaceID:        currentSpace.ID,
			Title:          title,
			Lease:          lease,
		},
	)
	if err != nil {
		if errors.Is(err, ai.ErrQuickReaderSessionExpired) {
			apiWriteProblem(
				w,
				r,
				http.StatusConflict,
				apiCodeQuickSessionExpired,
				"quick reader session is absent or expired",
			)
			return
		}
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]string{"conversationId": conversation.GetId()})
}

func (a *API) handleQuickReaderChat(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	currentSpace, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	materialID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload quickReaderChatRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	payload.QuickSessionID = strings.TrimSpace(payload.QuickSessionID)
	payload.ClientRequestID = strings.TrimSpace(payload.ClientRequestID)
	payload.SelectedText = strings.TrimSpace(payload.SelectedText)
	payload.Anchor = strings.TrimSpace(payload.Anchor)
	payload.Action = strings.ToUpper(strings.TrimSpace(payload.Action))
	payload.ContextBefore = strings.TrimSpace(payload.ContextBefore)
	payload.ContextAfter = strings.TrimSpace(payload.ContextAfter)
	payload.Question = strings.TrimSpace(payload.Question)
	if payload.QuickSessionID == "" {
		if payload.ClientRequestID != "" {
			payload.QuickSessionID = payload.ClientRequestID
		} else {
			payload.QuickSessionID = util.NewRequestID()
		}
	}
	if !validQuickReaderSessionID(payload.QuickSessionID) ||
		!validQuickReaderText(payload.SelectedText, 20_000) ||
		!validQuickReaderText(payload.Question, 4_000) ||
		payload.SelectedText == "" ||
		payload.Anchor == "" ||
		payload.Question == "" {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	if payload.Action != "" && !validQuickReaderAction(payload.Action) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	readerContext, err := a.reading.GetReaderContext(
		r.Context(),
		actor,
		currentSpace.ID,
		materialID,
		payload.Anchor,
		payload.SelectedText,
	)
	if err != nil {
		apiWriteReadingError(w, r, err)
		return
	}
	lease, err := ai.NewRunLease(actor, currentSpace.ID, "", nil, a.runLeaseTTL)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	stream, err := newAPISSEWriter(w, apiServiceRequestID(r))
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	events, err := a.assistant.QuickReaderChat(r.Context(), ai.QuickReaderChatRequest{
		RequestID:      apiServiceRequestID(r),
		QuickSessionID: payload.QuickSessionID,
		MaterialID:     materialID,
		MaterialTitle:  readerContext.Material.Title,
		SelectedText:   readerContext.SelectedText,
		ContextBefore:  readerContext.PreviousText,
		ContextAfter:   readerContext.NextText,
		Question:       payload.Question,
		Action:         payload.Action,
		Lease:          lease,
	})
	if err != nil {
		_ = stream.Write(apiSSEEvent{
			Event:     "error",
			ErrorCode: "ASSISTANT_UNAVAILABLE",
			Message:   "quick reader service is unavailable",
		})
		return
	}
	a.relayAssistantStream(r.Context(), stream, events)
}

func validQuickReaderText(value string, maxRunes int) bool {
	return value == "" || (utf8.ValidString(value) && utf8.RuneCountInString(value) <= maxRunes)
}

func validQuickReaderSessionID(value string) bool {
	if value == "" || len(value) > 128 {
		return false
	}
	for _, character := range value {
		if (character >= 'a' && character <= 'z') ||
			(character >= 'A' && character <= 'Z') ||
			(character >= '0' && character <= '9') ||
			character == '.' || character == '_' || character == '-' {
			continue
		}
		return false
	}
	return true
}

func validQuickReaderAction(value string) bool {
	switch value {
	case "EXPLAIN", "SUMMARY", "TRANSLATE", "EXTRACT_POINTS", "CREATE_RECITATION", "CUSTOM":
		return true
	default:
		return false
	}
}

func apiWriteReadingError(w http.ResponseWriter, r *http.Request, err error) {
	switch {
	case errors.Is(err, reading.ErrInvalidInput):
		apiWriteProblem(w, r, http.StatusBadRequest, apiCodeInvalid, "invalid reading request")
	case errors.Is(err, reading.ErrSelectionMismatch):
		apiWriteProblem(w, r, http.StatusBadRequest, apiCodeInvalid, "selected text does not belong to the requested section")
	case errors.Is(err, reading.ErrMaterialNotFound),
		errors.Is(err, reading.ErrSectionNotFound):
		apiWriteProblem(w, r, http.StatusNotFound, apiCodeNotFound, "reading resource not found")
	default:
		apiWriteError(w, r, err)
	}
}

func toReadingMaterialDTO(item reading.Material) readingMaterialDTO {
	return readingMaterialDTO{
		ID:              item.PublicID,
		Title:           item.Title,
		Summary:         item.Summary,
		SourceType:      item.SourceType,
		ParseStatus:     item.ParseStatus,
		Version:         item.Version,
		ProgressPercent: item.ProgressPercent,
		UpdatedAt:       item.UpdatedAt.UTC().Format(time.RFC3339Nano),
	}
}

func toReadingSectionDTO(section reading.Section) readingSectionDTO {
	return readingSectionDTO{
		ID:     section.PublicID,
		Index:  section.Index,
		PageNo: section.PageNo,
		Title:  section.Title,
		Text:   section.Text,
		Anchor: section.Anchor,
	}
}

func toReadingContentDTO(content reading.Content) readingContentDTO {
	result := readingContentDTO{
		Material: toReadingMaterialDTO(content.Material),
		Current:  toReadingSectionDTO(content.Current),
		Progress: content.Progress,
	}
	if content.Previous != nil {
		previous := toReadingSectionDTO(*content.Previous)
		result.Previous = &previous
	}
	if content.Next != nil {
		next := toReadingSectionDTO(*content.Next)
		result.Next = &next
	}
	return result
}

func (a *API) handleFeatureTextStream(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	currentSpace, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload featureTextRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	payload.Scene = strings.TrimSpace(payload.Scene)
	payload.Prompt = strings.TrimSpace(payload.Prompt)
	payload.Context = strings.TrimSpace(payload.Context)
	if (payload.Scene != "learning_summary" && payload.Scene != "learning_remark") ||
		!validQuickReaderText(payload.Prompt, 8_000) ||
		!validQuickReaderText(payload.Context, 20_000) ||
		payload.Prompt == "" ||
		payload.Context == "" {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	lease, err := ai.NewRunLease(actor, currentSpace.ID, "", nil, a.runLeaseTTL)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	stream, err := newAPISSEWriter(w, apiServiceRequestID(r))
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	events, err := a.assistant.QuickReaderChat(r.Context(), ai.QuickReaderChatRequest{
		RequestID:      apiServiceRequestID(r),
		QuickSessionID: util.NewRequestID(),
		MaterialID:     payload.Scene,
		MaterialTitle:  "学习空间一次性生成",
		SelectedText:   payload.Context,
		Question:       payload.Prompt,
		Lease:          lease,
	})
	if err != nil {
		_ = stream.Write(apiSSEEvent{
			Event:     "error",
			ErrorCode: "ASSISTANT_UNAVAILABLE",
			Message:   "feature text service is unavailable",
		})
		return
	}
	a.relayAssistantStream(r.Context(), stream, events)
}
