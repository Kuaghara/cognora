package httptransport

import (
	"context"
	"errors"
	"net/http"
	"strings"
	"time"
	"unicode/utf8"

	zhijianv1 "github.com/Kuaghara/complection/api/proto/gen/go/zhijian/v1"
	"github.com/Kuaghara/complection/business-api/internal/ai"
	"github.com/Kuaghara/complection/business-api/internal/recommendation"
	"github.com/Kuaghara/complection/business-api/internal/report"
	"github.com/Kuaghara/complection/business-api/internal/wrongbook"
)

type wrongBookAddRequest struct {
	ItemID         string `json:"itemId"`
	KnowledgeTag   string `json:"knowledgeTag"`
	SourceRecordID string `json:"sourceRecordId"`
	QuestionText   string `json:"questionText"`
	WrongAnswer    string `json:"wrongAnswer"`
	CorrectAnswer  string `json:"correctAnswer"`
	Note           string `json:"note"`
	Priority       int    `json:"priority"`
}

type wrongBookManualAddRequest struct {
	KnowledgeTag  string `json:"knowledgeTag"`
	QuestionText  string `json:"questionText"`
	WrongAnswer   string `json:"wrongAnswer"`
	CorrectAnswer string `json:"correctAnswer"`
	Priority      int    `json:"priority"`
}

type wrongBookUpdateRequest struct {
	KnowledgeTag *string `json:"knowledgeTag"`
	Priority     *int    `json:"priority"`
	Note         *string `json:"note"`
}

type wrongBookCleanupRequest struct {
	RawText        string `json:"rawText"`
	SourceRecordID string `json:"sourceRecordId"`
	TextKind       string `json:"textKind"`
}

type textCorrectionDTO struct {
	From string `json:"from"`
	To   string `json:"to"`
	Type string `json:"type"`
}

type wrongBookCleanupDTO struct {
	RawText           string              `json:"rawText"`
	CorrectedText     string              `json:"correctedText"`
	Corrections       []textCorrectionDTO `json:"corrections"`
	Confidence        float64             `json:"confidence"`
	Source            string              `json:"source"`
	CorrectionSource  string              `json:"correctionSource"`
	NeedsConfirmation bool                `json:"needsConfirmation"`
	AutoApplied       bool                `json:"autoApplied"`
}

type wrongBookEntryDTO struct {
	PublicID       string `json:"publicId"`
	ItemID         string `json:"itemId"`
	KnowledgeTag   string `json:"knowledgeTag"`
	Source         string `json:"source"`
	SourceRecordID string `json:"sourceRecordId"`
	QuestionText   string `json:"questionText"`
	WrongAnswer    string `json:"wrongAnswer"`
	CorrectAnswer  string `json:"correctAnswer"`
	Note           string `json:"note"`
	Priority       int    `json:"priority"`
	ErrorCount     int    `json:"errorCount"`
	CreatedAt      string `json:"createdAt"`
	UpdatedAt      string `json:"updatedAt"`
}

type wrongBookPageDTO struct {
	Items   []wrongBookEntryDTO `json:"items"`
	Page    int                 `json:"page"`
	Size    int                 `json:"size"`
	Total   int                 `json:"total"`
	HasNext bool                `json:"hasNext"`
	Offset  int                 `json:"offset"`
	Limit   int                 `json:"limit"`
	HasMore bool                `json:"hasMore"`
}

type knowledgeTagDTO struct {
	KnowledgeTag string `json:"knowledgeTag"`
	MasteryLevel int    `json:"masteryLevel"`
	WrongCount   int    `json:"wrongCount"`
	UpdatedAt    string `json:"updatedAt"`
}

type recommendationGenerateRequest struct {
	KnowledgeTags []string `json:"knowledgeTags"`
	Count         int      `json:"count"`
	Source        string   `json:"source"`
}

type recommendationItemDTO struct {
	PublicID      string   `json:"publicId"`
	GroupID       string   `json:"groupId"`
	Question      string   `json:"question"`
	AnswerText    string   `json:"answerText"`
	KnowledgeTags []string `json:"knowledgeTags"`
	Reason        string   `json:"reason"`
	Priority      int      `json:"priority"`
	Source        string   `json:"source"`
	CreatedAt     string   `json:"createdAt"`
}

type recommendationGenerateDTO struct {
	GroupID           string                  `json:"groupId"`
	Items             []recommendationItemDTO `json:"items"`
	Source            string                  `json:"source"`
	DeduplicatedCount int                     `json:"deduplicatedCount"`
}

// WrongBookService is the transport boundary for wrong-book operations.
type WrongBookService interface {
	List(ctx context.Context, actorUserID string, options wrongbook.ListOptions) (wrongbook.ListPage, error)
	Add(ctx context.Context, actorUserID string, input wrongbook.AddInput) (wrongbook.Entry, error)
	AddManual(
		ctx context.Context,
		actorUserID string,
		input wrongbook.AddManualInput,
	) (wrongbook.Entry, error)
	Update(
		ctx context.Context,
		actorUserID string,
		publicID string,
		input wrongbook.UpdateInput,
	) (wrongbook.Entry, error)
	Delete(ctx context.Context, actorUserID, publicID string) error
	CorrectQuestionBySource(
		ctx context.Context,
		actorUserID string,
		sourceRecordID string,
		correctedText string,
	) (bool, error)
	KnowledgeTags(ctx context.Context, actorUserID string) ([]wrongbook.KnowledgeTag, error)
}

// RecommendationService is the transport boundary for recommendation operations.
type RecommendationService interface {
	Generate(
		ctx context.Context,
		actorUserID string,
		input recommendation.GenerateInput,
	) (recommendation.GenerateResult, error)
	List(ctx context.Context, actorUserID string) ([]recommendation.Item, error)
	Delete(ctx context.Context, actorUserID, publicID string) error
}

// ReportService is the transport boundary for weekly reporting.
type ReportService interface {
	Weekly(ctx context.Context, actorUserID string) (report.WeeklyReport, error)
	InterpretAt(
		ctx context.Context,
		actorUserID string,
		anchor time.Time,
	) (report.Interpretation, error)
}

type dailyReportDTO struct {
	Date            string  `json:"date"`
	ProblemCount    int     `json:"problemCount"`
	CorrectCount    int     `json:"correctCount"`
	ReciteCount     int     `json:"reciteCount"`
	AverageAccuracy float64 `json:"averageAccuracy"`
}

type knowledgeTagStatDTO struct {
	KnowledgeTag string `json:"knowledgeTag"`
	ProblemCount int    `json:"problemCount"`
	WrongCount   int    `json:"wrongCount"`
}

type weeklyReportDTO struct {
	WeekStart       string                `json:"weekStart"`
	WeekEnd         string                `json:"weekEnd"`
	ProblemCount    int                   `json:"problemCount"`
	CorrectCount    int                   `json:"correctCount"`
	ReciteCount     int                   `json:"reciteCount"`
	AverageAccuracy float64               `json:"averageAccuracy"`
	Daily           []dailyReportDTO      `json:"daily"`
	KnowledgeTags   []knowledgeTagStatDTO `json:"knowledgeTags"`
}

type reportInterpretRequest struct {
	WeekStart string `json:"weekStart"`
}

type apiSSEEvent struct {
	Event        string `json:"event"`
	RequestID    string `json:"requestId"`
	RunID        string `json:"runId,omitempty"`
	ResourceID   string `json:"resourceId,omitempty"`
	StateVersion int64  `json:"stateVersion,omitempty"`
	Seq          int    `json:"seq"`
	Timestamp    string `json:"timestamp"`
	Module       string `json:"module,omitempty"`
	Stage        string `json:"stage,omitempty"`
	Field        string `json:"field,omitempty"`
	Percent      *int   `json:"percent,omitempty"`
	Delta        string `json:"delta,omitempty"`
	Result       any    `json:"result,omitempty"`
	ErrorCode    string `json:"errorCode,omitempty"`
	Message      string `json:"message,omitempty"`
}

func (a *API) mountLearningDataRoutes(mux *http.ServeMux) {
	if a.wrongBook != nil {
		mux.HandleFunc("/api/wrongbook", apiMethods(
			apiMethod{
				method:  http.MethodGet,
				handler: a.requireBearer(a.handleListWrongBook),
			},
			apiMethod{
				method:  http.MethodPost,
				handler: a.requireBearer(a.idempotent(a.handleAddManualWrongBook)),
			},
		))
		mux.HandleFunc("/api/wrongbook/photo/add", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.idempotent(a.handleAddPhotoWrongBook)),
		}))
		mux.HandleFunc("/api/wrongbook/recite/add", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.idempotent(a.handleAddReciteWrongBook)),
		}))
		if a.assistant != nil {
			mux.HandleFunc("/api/wrongbook/cleanup", apiMethods(apiMethod{
				method:  http.MethodPost,
				handler: a.requireBearer(a.idempotent(a.handleWrongBookCleanup)),
			}))
		}
		mux.HandleFunc("/api/wrongbook/{wrongBookPublicId}", apiMethods(
			apiMethod{
				method:  http.MethodPatch,
				handler: a.requireBearer(a.idempotent(a.handleUpdateWrongBook)),
			},
			apiMethod{
				method:  http.MethodDelete,
				handler: a.requireBearer(a.idempotent(a.handleDeleteWrongBook)),
			},
		))
		mux.HandleFunc("/api/knowledge-tags", apiMethods(apiMethod{
			method:  http.MethodGet,
			handler: a.requireBearer(a.handleKnowledgeTags),
		}))
	}
	if a.recommendations != nil {
		mux.HandleFunc("/api/recommendations", apiMethods(apiMethod{
			method:  http.MethodGet,
			handler: a.requireBearer(a.handleListRecommendations),
		}))
		mux.HandleFunc("/api/recommendations/generate", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handleGenerateRecommendations),
		}))
		mux.HandleFunc("/api/recommendations/{id}", apiMethods(apiMethod{
			method:  http.MethodDelete,
			handler: a.requireBearer(a.idempotent(a.handleDeleteRecommendation)),
		}))
	}
	if a.reports != nil {
		mux.HandleFunc("/api/reports/weekly", apiMethods(apiMethod{
			method:  http.MethodGet,
			handler: a.requireBearer(a.handleWeeklyReport),
		}))
		mux.HandleFunc("/api/reports/weekly/interpret/stream", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handleInterpretWeeklyReport),
		}))
	}
}

func (a *API) handleWrongBookCleanup(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	currentSpace, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	var payload wrongBookCleanupRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	payload.RawText = strings.TrimSpace(payload.RawText)
	payload.SourceRecordID = strings.TrimSpace(payload.SourceRecordID)
	payload.TextKind = strings.ToUpper(strings.TrimSpace(payload.TextKind))
	textKind, ok := wrongBookTextKinds[payload.TextKind]
	if !ok || payload.RawText == "" || payload.SourceRecordID == "" ||
		utf8.RuneCountInString(payload.RawText) > 20_000 ||
		utf8.RuneCountInString(payload.SourceRecordID) > 128 {
		apiWriteLearningDataError(w, r, errInvalidRequest)
		return
	}
	lease, err := ai.NewRunLease(actor, currentSpace.ID, "", nil, a.runLeaseTTL)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	corrected, err := a.assistant.CorrectText(r.Context(), ai.CorrectTextRequest{
		RequestID:      apiServiceRequestID(r),
		RawText:        payload.RawText,
		SourceRecordID: payload.SourceRecordID,
		TextKind:       textKind,
		Lease:          lease,
	})
	if err != nil {
		apiWriteProblem(
			w,
			r,
			http.StatusServiceUnavailable,
			apiCodeAIServiceUnavailable,
			"text correction service is unavailable",
		)
		return
	}
	autoApplied := correctionCanAutoApply(payload.RawText, corrected)
	if autoApplied {
		if _, updateErr := a.wrongBook.CorrectQuestionBySource(
			r.Context(),
			actor,
			payload.SourceRecordID,
			corrected.GetCorrectedText(),
		); updateErr != nil {
			autoApplied = false
		}
	}
	corrections := make([]textCorrectionDTO, 0, len(corrected.GetCorrections()))
	for _, item := range corrected.GetCorrections() {
		corrections = append(corrections, textCorrectionDTO{
			From: item.GetFrom(),
			To:   item.GetTo(),
			Type: correctionTypeName(item.GetType()),
		})
	}
	apiWriteSuccess(w, r, wrongBookCleanupDTO{
		RawText:           payload.RawText,
		CorrectedText:     corrected.GetCorrectedText(),
		Corrections:       corrections,
		Confidence:        corrected.GetConfidence(),
		Source:            "SERVER_HARNESS",
		CorrectionSource:  "SERVER_HARNESS",
		NeedsConfirmation: corrected.GetNeedsConfirmation() || !autoApplied,
		AutoApplied:       autoApplied,
	})
}

var wrongBookTextKinds = map[string]zhijianv1.TextKind{
	"QUESTION": zhijianv1.TextKind_TEXT_KIND_QUESTION,
	"ANSWER":   zhijianv1.TextKind_TEXT_KIND_ANSWER,
	"NOTE":     zhijianv1.TextKind_TEXT_KIND_NOTE,
}

func correctionTypeName(value zhijianv1.CorrectionType) string {
	switch value {
	case zhijianv1.CorrectionType_CORRECTION_TYPE_TYPO:
		return "TYPO"
	case zhijianv1.CorrectionType_CORRECTION_TYPE_PUNCTUATION:
		return "PUNCTUATION"
	case zhijianv1.CorrectionType_CORRECTION_TYPE_FORMAT:
		return "FORMAT"
	default:
		return "UNSPECIFIED"
	}
}

func correctionCanAutoApply(raw string, response *zhijianv1.CorrectTextResponse) bool {
	if response == nil || response.GetConfidence() < 0.90 ||
		response.GetNeedsConfirmation() ||
		strings.TrimSpace(response.GetCorrectedText()) == "" ||
		response.GetCorrectedText() == raw {
		return false
	}
	for _, correction := range response.GetCorrections() {
		switch correction.GetType() {
		case zhijianv1.CorrectionType_CORRECTION_TYPE_TYPO,
			zhijianv1.CorrectionType_CORRECTION_TYPE_PUNCTUATION,
			zhijianv1.CorrectionType_CORRECTION_TYPE_FORMAT:
		default:
			return false
		}
	}
	return formulaTokenSignature(raw) == formulaTokenSignature(response.GetCorrectedText())
}

func formulaTokenSignature(value string) string {
	replacer := strings.NewReplacer(
		"⁰", "^0", "¹", "^1", "²", "^2", "³", "^3", "⁴", "^4",
		"⁵", "^5", "⁶", "^6", "⁷", "^7", "⁸", "^8", "⁹", "^9",
		"×", "*", "÷", "/", "−", "-", "–", "-", "—", "-", "~", "^",
		"０", "0", "１", "1", "２", "2", "３", "3", "４", "4",
		"５", "5", "６", "6", "７", "7", "８", "8", "９", "9",
	)
	normalized := replacer.Replace(value)
	var signature strings.Builder
	for _, character := range normalized {
		if (character >= '0' && character <= '9') ||
			strings.ContainsRune("+-*/=<>^().", character) {
			signature.WriteRune(character)
		}
	}
	return signature.String()
}

func (a *API) handleListWrongBook(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	offset, err := apiOptionalQueryInt(r, "offset")
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	limit, err := apiOptionalQueryInt(r, "limit")
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	if size, sizeErr := apiOptionalQueryInt(r, "size"); sizeErr != nil {
		apiWriteLearningDataError(w, r, sizeErr)
		return
	} else if size > 0 && limit == 0 {
		limit = size
	}
	if pageNum, pageErr := apiOptionalQueryInt(r, "page"); pageErr != nil {
		apiWriteLearningDataError(w, r, pageErr)
		return
	} else if pageNum > 0 && offset == 0 {
		effectiveSize := limit
		if effectiveSize <= 0 {
			effectiveSize = wrongbook.DefaultListLimit
		}
		offset = (pageNum - 1) * effectiveSize
	}
	page, err := a.wrongBook.List(r.Context(), actor, wrongbook.ListOptions{
		Offset: offset,
		Limit:  limit,
		Tag:    strings.TrimSpace(r.URL.Query().Get("knowledgeTag")),
	})
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	items := make([]wrongBookEntryDTO, 0, len(page.Items))
	for _, item := range page.Items {
		items = append(items, toWrongBookEntryDTO(item))
	}
	effectiveLimit := page.Limit
	if effectiveLimit <= 0 {
		effectiveLimit = wrongbook.DefaultListLimit
	}
	pageIndex := (page.Offset / effectiveLimit) + 1
	totalEstimate := page.Offset + len(items)
	if page.HasMore {
		totalEstimate++
	}
	apiWriteSuccess(w, r, wrongBookPageDTO{
		Items:   items,
		Page:    pageIndex,
		Size:    effectiveLimit,
		Total:   totalEstimate,
		HasNext: page.HasMore,
		Offset:  page.Offset,
		Limit:   page.Limit,
		HasMore: page.HasMore,
	})
}

func (a *API) handleAddPhotoWrongBook(w http.ResponseWriter, r *http.Request) {
	a.handleAddWrongBook(w, r, wrongbook.SourcePhoto)
}

func (a *API) handleAddManualWrongBook(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	var payload wrongBookManualAddRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	item, err := a.wrongBook.AddManual(r.Context(), actor, wrongbook.AddManualInput{
		KnowledgeTag:  payload.KnowledgeTag,
		QuestionText:  payload.QuestionText,
		WrongAnswer:   payload.WrongAnswer,
		CorrectAnswer: payload.CorrectAnswer,
		Priority:      payload.Priority,
	})
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toWrongBookEntryDTO(item))
}

func (a *API) handleAddReciteWrongBook(w http.ResponseWriter, r *http.Request) {
	a.handleAddWrongBook(w, r, wrongbook.SourceRecite)
}

func (a *API) handleAddWrongBook(
	w http.ResponseWriter,
	r *http.Request,
	source wrongbook.Source,
) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	var payload wrongBookAddRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	item, err := a.wrongBook.Add(r.Context(), actor, wrongbook.AddInput{
		ItemID:         payload.ItemID,
		KnowledgeTag:   payload.KnowledgeTag,
		Source:         source,
		SourceRecordID: payload.SourceRecordID,
		QuestionText:   payload.QuestionText,
		WrongAnswer:    payload.WrongAnswer,
		CorrectAnswer:  payload.CorrectAnswer,
		Note:           payload.Note,
		Priority:       payload.Priority,
	})
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toWrongBookEntryDTO(item))
}

func (a *API) handleUpdateWrongBook(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	publicID, err := apiPathValue(r, "wrongBookPublicId")
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	var payload wrongBookUpdateRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	if payload.KnowledgeTag == nil && payload.Priority == nil && payload.Note == nil {
		apiWriteLearningDataError(w, r, errInvalidRequest)
		return
	}
	item, err := a.wrongBook.Update(r.Context(), actor, publicID, wrongbook.UpdateInput{
		KnowledgeTag: payload.KnowledgeTag,
		Priority:     payload.Priority,
		Note:         payload.Note,
	})
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toWrongBookEntryDTO(item))
}

func (a *API) handleDeleteWrongBook(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	publicID, err := apiPathValue(r, "wrongBookPublicId")
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	if err := a.wrongBook.Delete(r.Context(), actor, publicID); err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]any{"deleted": true, "publicId": publicID})
}

func (a *API) handleKnowledgeTags(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	tags, err := a.wrongBook.KnowledgeTags(r.Context(), actor)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	items := make([]knowledgeTagDTO, 0, len(tags))
	for _, tag := range tags {
		items = append(items, knowledgeTagDTO{
			KnowledgeTag: tag.KnowledgeTag,
			MasteryLevel: tag.MasteryLevel,
			WrongCount:   tag.WrongCount,
			UpdatedAt:    apiFormatTime(tag.UpdatedAt),
		})
	}
	apiWriteSuccess(w, r, map[string]any{"items": items})
}

func (a *API) handleListRecommendations(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	items, err := a.recommendations.List(r.Context(), actor)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]any{"items": toRecommendationItemDTOs(items)})
}

func (a *API) handleGenerateRecommendations(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	idempotencyKey, err := apiMutationIdempotencyKey(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	var payload recommendationGenerateRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	result, err := a.recommendations.Generate(r.Context(), actor, recommendation.GenerateInput{
		KnowledgeTags:  payload.KnowledgeTags,
		Count:          payload.Count,
		IdempotencyKey: idempotencyKey,
		Source:         payload.Source,
	})
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	source := "AI"
	if len(result.Items) > 0 && result.Items[0].Source != "" {
		source = result.Items[0].Source
	}
	apiWriteSuccess(w, r, recommendationGenerateDTO{
		GroupID:           result.GroupID,
		Items:             toRecommendationItemDTOs(result.Items),
		Source:            source,
		DeduplicatedCount: result.DeduplicatedCount,
	})
}

func (a *API) handleDeleteRecommendation(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	publicID, err := apiPathValue(r, "id")
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	if err := a.recommendations.Delete(r.Context(), actor, publicID); err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]any{"deleted": true, "publicId": publicID})
}

func (a *API) handleWeeklyReport(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	weekly, err := a.reports.Weekly(r.Context(), actor)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toWeeklyReportDTO(weekly))
}

type streamingReportService interface {
	InterpretStreamAt(
		ctx context.Context,
		actorUserID string,
		anchor time.Time,
		onDelta func(string) error,
	) (report.Interpretation, error)
}

func (a *API) handleInterpretWeeklyReport(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	var payload reportInterpretRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	anchor := time.Now().UTC().AddDate(0, 0, -6)
	if strings.TrimSpace(payload.WeekStart) != "" {
		anchor, err = time.Parse("2006-01-02", payload.WeekStart)
		if err != nil {
			apiWriteLearningDataError(w, r, errInvalidRequest)
			return
		}
	}
	stream, err := newAPISSEWriter(w, apiServiceRequestID(r))
	if err != nil {
		apiWriteLearningDataError(w, r, err)
		return
	}
	if err := stream.Write(apiSSEEvent{Event: "start"}); err != nil {
		return
	}
	if err := stream.Write(apiSSEEvent{Event: "stage", Stage: "aggregate_report"}); err != nil {
		return
	}

	stopHeartbeat := make(chan struct{})
	heartbeatDone := make(chan struct{})
	heartbeatInterval := positiveDurationOr(a.sseHeartbeat, 15*time.Second)
	go func() {
		defer close(heartbeatDone)
		ticker := time.NewTicker(heartbeatInterval)
		defer ticker.Stop()
		for {
			select {
			case <-stopHeartbeat:
				return
			case <-r.Context().Done():
				return
			case <-ticker.C:
				if writeErr := stream.Write(apiSSEEvent{Event: "heartbeat"}); writeErr != nil {
					return
				}
			}
		}
	}()

	var (
		interpreted   report.Interpretation
		streamedDelta bool
	)
	if streamer, ok := a.reports.(streamingReportService); ok {
		interpreted, err = streamer.InterpretStreamAt(r.Context(), actor, anchor, func(delta string) error {
			if delta == "" {
				return nil
			}
			streamedDelta = true
			return stream.Write(apiSSEEvent{
				Event: "delta",
				Field: "content",
				Delta: delta,
			})
		})
	} else {
		interpreted, err = a.reports.InterpretAt(r.Context(), actor, anchor)
	}
	close(stopHeartbeat)
	<-heartbeatDone

	if err != nil && !errors.Is(err, report.ErrInterpreterUnavailable) {
		if r.Context().Err() != nil {
			_ = stream.Write(apiSSEEvent{
				Event:   "cancelled",
				Message: "report interpretation cancelled",
			})
			return
		}
		_ = stream.Write(apiSSEEvent{
			Event:     "error",
			ErrorCode: "REPORT_INTERPRET_FAILED",
			Message:   "report interpretation failed",
		})
		return
	}
	if !streamedDelta {
		for _, chunk := range apiSplitStreamText(interpreted.Text, 24) {
			if err := stream.Write(apiSSEEvent{
				Event: "delta",
				Field: "content",
				Delta: chunk,
			}); err != nil {
				return
			}
		}
	}
	if err := stream.Write(apiSSEEvent{
		Event:  "final",
		Result: map[string]string{"text": interpreted.Text, "source": interpreted.Source},
	}); err != nil {
		return
	}
	_ = stream.Write(apiSSEEvent{Event: "done"})
}

func toWrongBookEntryDTO(item wrongbook.Entry) wrongBookEntryDTO {
	return wrongBookEntryDTO{
		PublicID:       item.PublicID,
		ItemID:         item.ItemID,
		KnowledgeTag:   item.KnowledgeTag,
		Source:         string(item.Source),
		SourceRecordID: item.SourceRecordID,
		QuestionText:   item.QuestionText,
		WrongAnswer:    item.WrongAnswer,
		CorrectAnswer:  item.CorrectAnswer,
		Note:           item.Note,
		Priority:       item.Priority,
		ErrorCount:     item.ErrorCount,
		CreatedAt:      apiFormatTime(item.CreatedAt),
		UpdatedAt:      apiFormatTime(item.UpdatedAt),
	}
}

func toRecommendationItemDTOs(items []recommendation.Item) []recommendationItemDTO {
	result := make([]recommendationItemDTO, 0, len(items))
	for _, item := range items {
		result = append(result, recommendationItemDTO{
			PublicID:      item.PublicID,
			GroupID:       item.GroupID,
			Question:      item.Question,
			AnswerText:    item.AnswerText,
			KnowledgeTags: apiNonNilStrings(item.KnowledgeTags),
			Reason:        item.Reason,
			Priority:      item.Priority,
			Source:        item.Source,
			CreatedAt:     apiFormatTime(item.CreatedAt),
		})
	}
	return result
}

func toWeeklyReportDTO(weekly report.WeeklyReport) weeklyReportDTO {
	daily := make([]dailyReportDTO, 0, len(weekly.Daily))
	for _, item := range weekly.Daily {
		daily = append(daily, dailyReportDTO{
			Date:            item.Date,
			ProblemCount:    item.ProblemCount,
			CorrectCount:    item.CorrectCount,
			ReciteCount:     item.ReciteCount,
			AverageAccuracy: item.AverageAccuracy,
		})
	}
	tags := make([]knowledgeTagStatDTO, 0, len(weekly.KnowledgeTags))
	for _, item := range weekly.KnowledgeTags {
		tags = append(tags, knowledgeTagStatDTO{
			KnowledgeTag: item.KnowledgeTag,
			ProblemCount: item.ProblemCount,
			WrongCount:   item.WrongCount,
		})
	}
	return weeklyReportDTO{
		WeekStart:       weekly.WeekStart.Format("2006-01-02"),
		WeekEnd:         weekly.WeekEnd.Format("2006-01-02"),
		ProblemCount:    weekly.ProblemCount,
		CorrectCount:    weekly.CorrectCount,
		ReciteCount:     weekly.ReciteCount,
		AverageAccuracy: weekly.AverageAccuracy,
		Daily:           daily,
		KnowledgeTags:   tags,
	}
}

func apiSplitStreamText(text string, runeLimit int) []string {
	if text == "" {
		return []string{}
	}
	if runeLimit <= 0 {
		runeLimit = 24
	}
	chunks := make([]string, 0, utf8.RuneCountInString(text)/runeLimit+1)
	runes := []rune(text)
	for start := 0; start < len(runes); start += runeLimit {
		end := min(start+runeLimit, len(runes))
		chunks = append(chunks, string(runes[start:end]))
	}
	return chunks
}

func apiWriteLearningDataError(w http.ResponseWriter, r *http.Request, err error) {
	switch {
	case errors.Is(err, errUnauthenticated),
		errors.Is(err, wrongbook.ErrInvalidActor),
		errors.Is(err, recommendation.ErrInvalidActor),
		errors.Is(err, report.ErrInvalidActor):
		apiWriteProblem(w, r, http.StatusUnauthorized, apiCodeUnauthenticated, "authentication required")
	case errors.Is(err, errInvalidRequest),
		errors.Is(err, wrongbook.ErrInvalidInput),
		errors.Is(err, recommendation.ErrInvalidInput):
		apiWriteProblem(w, r, http.StatusBadRequest, apiCodeInvalid, "invalid request or business rule violation")
	case errors.Is(err, wrongbook.ErrNotFound),
		errors.Is(err, recommendation.ErrNotFound):
		apiWriteProblem(w, r, http.StatusNotFound, apiCodeNotFound, "resource not found")
	case errors.Is(err, wrongbook.ErrNoActiveSpace),
		errors.Is(err, recommendation.ErrNoActiveSpace),
		errors.Is(err, report.ErrNoActiveSpace):
		apiWriteProblem(w, r, http.StatusConflict, apiCodeNoActiveSpace, "no active learning space")
	case errors.Is(err, wrongbook.ErrConflict),
		errors.Is(err, recommendation.ErrIdempotencyConflict):
		apiWriteProblem(w, r, http.StatusConflict, apiCodeIdempotencyConflict, "request conflict")
	case errors.Is(err, wrongbook.ErrPublicIDRange):
		apiWriteProblem(
			w,
			r,
			http.StatusConflict,
			apiCodeWrongBookIDExhausted,
			"wrong-book public ID space is exhausted",
		)
	case errors.Is(err, recommendation.ErrIdempotencyInProgress):
		apiWriteProblem(w, r, http.StatusConflict, apiCodeOperationRunning, "operation is still running")
	case errors.Is(err, recommendation.ErrGeneratorUnavailable),
		errors.Is(err, report.ErrInterpreterUnavailable):
		apiWriteProblem(
			w,
			r,
			http.StatusServiceUnavailable,
			apiCodeAIServiceUnavailable,
			"AI service is unavailable",
		)
	default:
		apiWriteError(w, r, err)
	}
}
