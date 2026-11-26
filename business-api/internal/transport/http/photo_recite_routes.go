package httptransport

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/ai"
	"github.com/Kuaghara/complection/business-api/internal/photo"
	"github.com/Kuaghara/complection/business-api/internal/recite"
	"github.com/Kuaghara/complection/business-api/internal/util"
)

const (
	apiCodeJudgeSessionExpired = 4094
	apiMaxPhotoJSONBodyBytes   = 30 << 20
	apiMaxPhotoImageBytes      = 25 << 20
)

var (
	errPhotoFileStorageUnavailable = errors.New("photo file storage is not configured")
	errPhotoImageRequired          = errors.New("photo imageBase64 is required")
)

type photoOcrRequest struct {
	ImageBase64 string `json:"imageBase64"`
	MimeType    string `json:"mimeType"`
}

type photoOcrDTO struct {
	Text          string  `json:"text"`
	Engine        string  `json:"engine"`
	Model         string  `json:"model,omitempty"`
	Confidence    float64 `json:"confidence"`
	MinConfidence float64 `json:"minConfidence"`
	InferenceMS   float64 `json:"inferenceMs"`
}

type photoAnalyzeRequest struct {
	FileRef       string `json:"fileRef"`
	ImageBase64   string `json:"imageBase64"`
	MimeType      string `json:"mimeType"`
	ClientOCRText string `json:"clientOcrText"`
}

type photoAnswerRequest struct {
	JudgeSessionID string `json:"judgeSessionId"`
	FileRef        string `json:"fileRef"`
	ImageBase64    string `json:"imageBase64"`
	MimeType       string `json:"mimeType"`
	ClientOCRText  string `json:"clientOcrText"`
}

type photoSolutionDTO struct {
	Answer        string   `json:"answer"`
	Analysis      string   `json:"analysis"`
	KnowledgeTags []string `json:"knowledgeTags"`
}

type photoSolveDTO struct {
	Mode            string           `json:"mode"`
	ProblemRecordID string           `json:"problemRecordId"`
	JudgeSessionID  string           `json:"judgeSessionId"`
	QuestionText    string           `json:"questionText"`
	Solution        photoSolutionDTO `json:"solution"`
	ExpiresAt       string           `json:"expiresAt"`
	ResultSource    string           `json:"resultSource"`
}

type photoJudgeDTO struct {
	Mode            string   `json:"mode"`
	ProblemRecordID string   `json:"problemRecordId"`
	JudgeSessionID  string   `json:"judgeSessionId"`
	IsCorrect       bool     `json:"isCorrect"`
	Score           int      `json:"score"`
	ErrorType       string   `json:"errorType"`
	Explanation     string   `json:"explanation"`
	Analysis        string   `json:"analysis"`
	KnowledgeTags   []string `json:"knowledgeTags"`
	ResultSource    string   `json:"resultSource"`
}

type createReciteArticleRequest struct {
	Title            string `json:"title"`
	Content          string `json:"content"`
	SourceType       string `json:"sourceType"`
	SourceMaterialID string `json:"sourceMaterialId"`
	SourceSectionID  string `json:"sourceSectionId"`
}

type updateReciteArticleRequest struct {
	Title   *string `json:"title"`
	Content *string `json:"content"`
}

type reciteReviewRequest struct {
	TargetText    string  `json:"targetText"`
	ASRText       string  `json:"asrText"`
	ASRConfidence float64 `json:"asrConfidence"`
}

type reciteTranscriptRequest struct {
	ASRText            string   `json:"asrText"`
	ASRConfidence      float64  `json:"asrConfidence"`
	LowConfidenceWords []string `json:"lowConfidenceWords"`
}

type reciteArticleDTO struct {
	PublicID         string `json:"publicId"`
	Title            string `json:"title"`
	Content          string `json:"content"`
	SourceType       string `json:"sourceType"`
	SourceMaterialID string `json:"sourceMaterialId,omitempty"`
	SourceSectionID  string `json:"sourceSectionId,omitempty"`
	IsBuiltin        bool   `json:"isBuiltin"`
	CreatedAt        string `json:"createdAt"`
	UpdatedAt        string `json:"updatedAt"`
}

type reciteArticlePageDTO struct {
	Items   []reciteArticleDTO `json:"items"`
	Page    int                `json:"page"`
	Size    int                `json:"size"`
	Total   int                `json:"total"`
	HasNext bool               `json:"hasNext"`
	Offset  int                `json:"offset"`
	Limit   int                `json:"limit"`
	HasMore bool               `json:"hasMore"`
}

type reciteCheckSessionDTO struct {
	SessionID       string `json:"sessionId"`
	ArticlePublicID string `json:"articlePublicId"`
	ArticleTitle    string `json:"articleTitle"`
	TargetText      string `json:"targetText"`
	StartedAt       string `json:"startedAt"`
	ExpiresAt       string `json:"expiresAt"`
}

type reciteSuggestedActionDTO struct {
	Type  string `json:"type"`
	Label string `json:"label"`
}

type reciteCheckResultDTO struct {
	SessionID          string                     `json:"sessionId"`
	ArticlePublicID    string                     `json:"articlePublicId"`
	ArticleTitle       string                     `json:"articleTitle"`
	TargetText         string                     `json:"targetText"`
	ASRText            string                     `json:"asrText"`
	NormalizedASRText  string                     `json:"normalizedAsrText"`
	ASRConfidence      float64                    `json:"asrConfidence"`
	Accuracy           float64                    `json:"accuracy"`
	MissingWords       []string                   `json:"missingWords"`
	WrongWords         []string                   `json:"wrongWords"`
	LowConfidenceWords []string                   `json:"lowConfidenceWords"`
	Suggestion         string                     `json:"suggestion"`
	LowAccuracy        bool                       `json:"lowAccuracy"`
	ComparisonVersion  string                     `json:"comparisonVersion"`
	SuggestionSource   string                     `json:"suggestionSource"`
	SuggestedActions   []reciteSuggestedActionDTO `json:"suggestedActions"`
	FinishedAt         string                     `json:"finishedAt"`
}

type reciteRecordDTO struct {
	RecordID           string                     `json:"recordId"`
	ArticlePublicID    string                     `json:"articlePublicId"`
	SessionID          string                     `json:"sessionId"`
	ArticleTitle       string                     `json:"articleTitle"`
	TargetText         string                     `json:"targetText"`
	ASRText            string                     `json:"asrText"`
	NormalizedASRText  string                     `json:"normalizedAsrText"`
	ASRConfidence      *float64                   `json:"asrConfidence"`
	Accuracy           float64                    `json:"accuracy"`
	MissingWords       []string                   `json:"missingWords"`
	WrongWords         []string                   `json:"wrongWords"`
	LowConfidenceWords []string                   `json:"lowConfidenceWords"`
	Suggestion         string                     `json:"suggestion"`
	LowAccuracy        bool                       `json:"lowAccuracy"`
	ComparisonVersion  string                     `json:"comparisonVersion"`
	SuggestionSource   string                     `json:"suggestionSource"`
	SuggestedActions   []reciteSuggestedActionDTO `json:"suggestedActions"`
	CreatedAt          string                     `json:"createdAt"`
}

func (a *API) mountPhotoReciteRoutes(mux *http.ServeMux) {
	if a.inference != nil {
		mux.HandleFunc("/api/analyze/photo/ocr", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handlePhotoOCR),
		}))
	}
	if a.photos != nil {
		mux.HandleFunc("/api/analyze/photo/question", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handlePhotoQuestion),
		}))
		mux.HandleFunc("/api/analyze/photo/answer", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handlePhotoAnswer),
		}))
		mux.HandleFunc("/api/analyze/photo/question/stream", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handlePhotoQuestionStream),
		}))
		mux.HandleFunc("/api/analyze/photo/answer/stream", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handlePhotoAnswerStream),
		}))
	}

	if a.recite != nil {
		mux.HandleFunc("/api/recite/review", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handleReviewReciteText),
		}))
		mux.HandleFunc("/api/recite/articles", apiMethods(
			apiMethod{method: http.MethodGet, handler: a.requireBearer(a.handleListReciteArticles)},
			apiMethod{
				method:  http.MethodPost,
				handler: a.requireBearer(a.idempotent(a.handleCreateReciteArticle)),
			},
		))
		mux.HandleFunc("/api/recite/articles/{id}", apiMethods(
			apiMethod{
				method:  http.MethodPut,
				handler: a.requireBearer(a.idempotent(a.handleUpdateReciteArticle)),
			},
			apiMethod{
				method:  http.MethodDelete,
				handler: a.requireBearer(a.idempotent(a.handleDeleteReciteArticle)),
			},
		))
		mux.HandleFunc("/api/recite/articles/{id}/checks", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.idempotent(a.handleStartReciteCheck)),
		}))
		mux.HandleFunc("/api/recite/checks/{sessionId}/finish", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.idempotent(a.handleFinishReciteCheck)),
		}))
		mux.HandleFunc("/api/recite/checks/{sessionId}/transcript", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.idempotent(a.handleSubmitReciteTranscript)),
		}))
		mux.HandleFunc("/api/analyze/recite/{sessionId}/result/stream", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handleReciteResultStream),
		}))
		mux.HandleFunc("/api/recite/checks/{sessionId}/confirm", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.handleConfirmReciteCheck),
		}))
		mux.HandleFunc("/api/recite/checks/{sessionId}/cancel", apiMethods(apiMethod{
			method:  http.MethodPost,
			handler: a.requireBearer(a.idempotent(a.handleCancelReciteCheck)),
		}))
	}
}

func (a *API) handleReviewReciteText(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	var payload reciteReviewRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	result, err := a.recite.ReviewText(
		r.Context(),
		actor,
		payload.TargetText,
		payload.ASRText,
		payload.ASRConfidence,
	)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toReciteCheckResultDTO(result))
}

func (a *API) handlePhotoOCR(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	if a.spaces == nil || a.inference == nil {
		apiWriteProblem(w, r, http.StatusServiceUnavailable, apiCodeAIServiceUnavailable, "OCR service is not configured")
		return
	}
	currentSpace, err := a.spaces.GetCurrentSpace(r.Context(), actor)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload photoOcrRequest
	image, err := apiDecodePhotoMutation(w, r, &payload)
	if err != nil {
		apiWritePhotoReciteInputError(w, r, err)
		return
	}
	if len(image) == 0 {
		apiWritePhotoReciteInputError(w, r, errPhotoImageRequired)
		return
	}
	lease, err := ai.NewRunLease(actor, currentSpace.ID, "", nil, a.runLeaseTTL)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	response, err := a.inference.RecognizeOcr(r.Context(), ai.OcrRequest{
		RequestID: apiServiceRequestID(r),
		Image:     image,
		MIMEType:  payload.MimeType,
		Lease:     lease,
	})
	if err != nil {
		log.Printf("photo OCR requestId=%s failed: %v", apiServiceRequestID(r), err)
		apiWriteProblem(w, r, http.StatusServiceUnavailable, apiCodeAIServiceUnavailable, "OCR service is unavailable")
		return
	}
	apiWriteSuccess(w, r, photoOcrDTO{
		Text:          strings.TrimSpace(response.GetText()),
		Engine:        response.GetEngine(),
		Model:         response.GetModel(),
		Confidence:    response.GetConfidence(),
		MinConfidence: response.GetMinConfidence(),
		InferenceMS:   response.GetInferenceMs(),
	})
}

func (a *API) handlePhotoQuestion(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	idempotencyKey, err := apiMutationIdempotencyKey(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	var payload photoAnalyzeRequest
	image, err := apiDecodePhotoMutation(w, r, &payload)
	if err != nil {
		apiWritePhotoReciteInputError(w, r, err)
		return
	}

	result, err := a.photos.Solve(r.Context(), photo.SolveInput{
		ActorUserID:    actor,
		IdempotencyKey: idempotencyKey,
		RequestID:      apiServiceRequestID(r),
		Image:          image,
		MimeType:       payload.MimeType,
		ClientOCRText:  payload.ClientOCRText,
	})
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toPhotoSolveDTO(result))
}

func (a *API) handlePhotoQuestionStream(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	idempotencyKey, err := apiMutationIdempotencyKey(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	var payload photoAnalyzeRequest
	image, err := apiDecodePhotoMutation(w, r, &payload)
	if err != nil {
		apiWritePhotoReciteInputError(w, r, err)
		return
	}
	input := photo.SolveInput{
		ActorUserID:    actor,
		IdempotencyKey: idempotencyKey,
		RequestID:      apiServiceRequestID(r),
		Image:          image,
		MimeType:       payload.MimeType,
		ClientOCRText:  payload.ClientOCRText,
	}
	relayPhotoSSEStream(
		a,
		w,
		r,
		"photo_solve",
		func(emit photo.StreamEmitter) (photo.SolveResult, error) {
			if streaming, ok := a.photos.(photo.StreamingService); ok {
				return streaming.SolveStream(r.Context(), input, emit)
			}
			result, solveErr := a.photos.Solve(r.Context(), input)
			return result, solveErr
		},
		func(result photo.SolveResult) any {
			return toPhotoSolveDTO(result)
		},
	)
}

func (a *API) handlePhotoAnswer(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	idempotencyKey, err := apiMutationIdempotencyKey(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	var payload photoAnswerRequest
	image, err := apiDecodePhotoMutation(w, r, &payload)
	if err != nil {
		apiWritePhotoReciteInputError(w, r, err)
		return
	}
	if !apiRequireStrings(payload.JudgeSessionID) {
		apiWritePhotoReciteError(w, r, errInvalidRequest)
		return
	}

	result, err := a.photos.Judge(r.Context(), photo.JudgeInput{
		ActorUserID:    actor,
		IdempotencyKey: idempotencyKey,
		RequestID:      apiServiceRequestID(r),
		JudgeSessionID: payload.JudgeSessionID,
		Image:          image,
		MimeType:       payload.MimeType,
		ClientOCRText:  payload.ClientOCRText,
	})
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toPhotoJudgeDTO(result))
}

func (a *API) handlePhotoAnswerStream(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	idempotencyKey, err := apiMutationIdempotencyKey(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	var payload photoAnswerRequest
	image, err := apiDecodePhotoMutation(w, r, &payload)
	if err != nil {
		apiWritePhotoReciteInputError(w, r, err)
		return
	}
	if !apiRequireStrings(payload.JudgeSessionID) {
		apiWritePhotoReciteError(w, r, errInvalidRequest)
		return
	}
	input := photo.JudgeInput{
		ActorUserID:    actor,
		IdempotencyKey: idempotencyKey,
		RequestID:      apiServiceRequestID(r),
		JudgeSessionID: payload.JudgeSessionID,
		Image:          image,
		MimeType:       payload.MimeType,
		ClientOCRText:  payload.ClientOCRText,
	}
	relayPhotoSSEStream(
		a,
		w,
		r,
		"photo_judge",
		func(emit photo.StreamEmitter) (photo.JudgeResult, error) {
			if streaming, ok := a.photos.(photo.StreamingService); ok {
				return streaming.JudgeStream(r.Context(), input, emit)
			}
			result, judgeErr := a.photos.Judge(r.Context(), input)
			return result, judgeErr
		},
		func(result photo.JudgeResult) any {
			return toPhotoJudgeDTO(result)
		},
	)
}

func relayPhotoSSEStream[T any](
	a *API,
	w http.ResponseWriter,
	r *http.Request,
	stage string,
	run func(photo.StreamEmitter) (T, error),
	toResult func(T) any,
) {
	stream, err := newAPISSEWriter(w, apiServiceRequestID(r))
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	if err := stream.Write(apiSSEEvent{Event: "start", Stage: stage}); err != nil {
		return
	}
	type outcome struct {
		result T
		err    error
	}
	events := make(chan photo.StreamEvent)
	finished := make(chan outcome, 1)
	go func() {
		result, runErr := run(func(event photo.StreamEvent) error {
			select {
			case events <- event:
				return nil
			case <-r.Context().Done():
				return r.Context().Err()
			}
		})
		finished <- outcome{result: result, err: runErr}
	}()
	heartbeat := a.sseHeartbeat
	if heartbeat <= 0 {
		heartbeat = 15 * time.Second
	}
	ticker := time.NewTicker(heartbeat)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-ticker.C:
			if err := stream.Write(apiSSEEvent{Event: "heartbeat"}); err != nil {
				return
			}
		case event := <-events:
			eventName := strings.TrimSpace(event.Event)
			if eventName == "" {
				eventName = "progress"
			}
			if err := stream.Write(apiSSEEvent{
				Event: eventName,
				Stage: event.Stage,
				Field: event.Field,
				Delta: event.Delta,
			}); err != nil {
				return
			}
		case outcome := <-finished:
			if outcome.err != nil {
				log.Printf("photo/recite SSE stage=%s requestId=%s failed: %v", stage, apiServiceRequestID(r), outcome.err)
				problem, ok := apiClassifyPhotoReciteError(outcome.err)
				if !ok {
					problem = apiClassifyError(outcome.err)
				}
				_ = stream.Write(apiSSEEvent{
					Event:     "error",
					ErrorCode: strconv.Itoa(problem.code),
					Message:   problem.message,
				})
				return
			}
			if err := stream.Write(apiSSEEvent{
				Event:  "final",
				Result: toResult(outcome.result),
			}); err != nil {
				return
			}
			_ = stream.Write(apiSSEEvent{Event: "done"})
			return
		}
	}
}

func (a *API) handleListReciteArticles(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	options, err := apiReciteArticleListOptions(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	page, err := a.recite.ListArticles(r.Context(), actor, options)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toReciteArticlePageDTO(page))
}

func (a *API) handleCreateReciteArticle(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	var payload createReciteArticleRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	if !apiRequireStrings(payload.Title, payload.Content) {
		apiWritePhotoReciteError(w, r, errInvalidRequest)
		return
	}
	item, err := a.recite.CreateArticle(r.Context(), actor, recite.CreateArticleInput{
		Title:            payload.Title,
		Content:          payload.Content,
		SourceType:       recite.ArticleSource(payload.SourceType),
		SourceMaterialID: payload.SourceMaterialID,
		SourceSectionID:  payload.SourceSectionID,
	})
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toReciteArticleDTO(item))
}

func (a *API) handleUpdateReciteArticle(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	articleID, err := apiPathValue(r, "id")
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	var payload updateReciteArticleRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	if payload.Title == nil && payload.Content == nil {
		apiWritePhotoReciteError(w, r, errInvalidRequest)
		return
	}
	item, err := a.recite.UpdateArticle(r.Context(), actor, articleID, recite.UpdateArticleInput{
		Title:   payload.Title,
		Content: payload.Content,
	})
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toReciteArticleDTO(item))
}

func (a *API) handleDeleteReciteArticle(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	articleID, err := apiPathValue(r, "id")
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	if err := a.recite.DeleteArticle(r.Context(), actor, articleID); err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]any{"deleted": true, "publicId": articleID})
}

func (a *API) handleStartReciteCheck(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	articleID, err := apiPathValue(r, "id")
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	session, err := a.recite.StartCheck(r.Context(), actor, articleID)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toReciteCheckSessionDTO(session))
}

func (a *API) handleFinishReciteCheck(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	sessionID, err := apiPathValue(r, "sessionId")
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	result, err := a.recite.FinishCheck(r.Context(), actor, sessionID)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toReciteCheckResultDTO(result))
}

func (a *API) handleSubmitReciteTranscript(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	sessionID, err := apiPathValue(r, "sessionId")
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	var payload reciteTranscriptRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	if err := a.recite.SubmitTranscript(r.Context(), actor, sessionID, recite.ASRResult{
		Text:               payload.ASRText,
		Confidence:         payload.ASRConfidence,
		LowConfidenceWords: append([]string(nil), payload.LowConfidenceWords...),
	}); err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]any{"accepted": true, "sessionId": sessionID})
}

func (a *API) handleReciteResultStream(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	sessionID, err := apiPathValue(r, "sessionId")
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	stream, err := newAPISSEWriter(w, apiServiceRequestID(r))
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	if err := stream.Write(apiSSEEvent{
		Event:      "meta",
		ResourceID: sessionID,
		Module:     "recite",
		Stage:      "recite_result",
	}); err != nil {
		return
	}
	type outcome struct {
		result recite.CheckResult
		err    error
	}
	events := make(chan recite.StreamEvent)
	finished := make(chan outcome, 1)
	go func() {
		emit := func(event recite.StreamEvent) error {
			select {
			case events <- event:
				return nil
			case <-r.Context().Done():
				return r.Context().Err()
			}
		}
		var result recite.CheckResult
		var finishErr error
		if streaming, ok := a.recite.(recite.StreamingService); ok {
			result, finishErr = streaming.FinishCheckStream(r.Context(), actor, sessionID, emit)
		} else {
			result, finishErr = a.recite.FinishCheck(r.Context(), actor, sessionID)
		}
		finished <- outcome{result: result, err: finishErr}
	}()
	heartbeat := a.sseHeartbeat
	if heartbeat <= 0 {
		heartbeat = 15 * time.Second
	}
	ticker := time.NewTicker(heartbeat)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-ticker.C:
			if err := stream.Write(apiSSEEvent{Event: "heartbeat"}); err != nil {
				return
			}
		case event := <-events:
			eventName := strings.TrimSpace(event.Event)
			if eventName == "" {
				eventName = "progress"
			}
			if err := stream.Write(apiSSEEvent{
				Event: eventName,
				Stage: event.Stage,
				Field: event.Field,
				Delta: event.Delta,
			}); err != nil {
				return
			}
		case outcome := <-finished:
			if outcome.err != nil {
				if errors.Is(outcome.err, recite.ErrCheckCancelled) ||
					errors.Is(outcome.err, context.Canceled) {
					_ = stream.Write(apiSSEEvent{Event: "cancelled"})
					return
				}
				problem, ok := apiClassifyPhotoReciteError(outcome.err)
				if !ok {
					problem = apiClassifyError(outcome.err)
				}
				_ = stream.Write(apiSSEEvent{
					Event:     "error",
					ErrorCode: strconv.Itoa(problem.code),
					Message:   problem.message,
				})
				return
			}
			if err := stream.Write(apiSSEEvent{
				Event:  "final",
				Result: toReciteCheckResultDTO(outcome.result),
			}); err != nil {
				return
			}
			_ = stream.Write(apiSSEEvent{Event: "done"})
			return
		}
	}
}

func (a *API) handleConfirmReciteCheck(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	sessionID, err := apiPathValue(r, "sessionId")
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	idempotencyKey, err := apiMutationIdempotencyKey(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	record, err := a.recite.ConfirmCheck(r.Context(), actor, sessionID, idempotencyKey)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toReciteRecordDTO(record))
}

func (a *API) handleCancelReciteCheck(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	sessionID, err := apiPathValue(r, "sessionId")
	if err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	if err := a.recite.CancelCheck(r.Context(), actor, sessionID); err != nil {
		apiWritePhotoReciteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, map[string]any{"cancelled": true, "sessionId": sessionID})
}

func apiMutationIdempotencyKey(r *http.Request) (string, error) {
	key := strings.TrimSpace(r.Header.Get("Idempotency-Key"))
	if key == "" {
		return "", fmt.Errorf("%w: Idempotency-Key is required", errInvalidRequest)
	}
	return key, nil
}

func apiServiceRequestID(r *http.Request) string {
	requestID, _ := util.RequestIDFromContext(r.Context())
	if requestID != "" {
		return requestID
	}
	requestID = util.NormalizeRequestID(r.Header.Get(util.RequestIDHeader))
	if requestID != "" {
		return requestID
	}
	return util.NewRequestID()
}

func apiDecodePhotoJSONObject(w http.ResponseWriter, r *http.Request, destination any) error {
	if r.Body == nil {
		return fmt.Errorf("%w: request body is required", errInvalidRequest)
	}
	body, err := io.ReadAll(io.LimitReader(r.Body, apiMaxPhotoJSONBodyBytes+1))
	if err != nil {
		return fmt.Errorf("%w: read request body: %v", errInvalidRequest, err)
	}
	if len(body) > apiMaxPhotoJSONBodyBytes {
		return fmt.Errorf("%w: request body is too large", errInvalidRequest)
	}
	trimmed := bytes.TrimSpace(body)
	if len(trimmed) == 0 || trimmed[0] != '{' {
		return fmt.Errorf("%w: request body must be a JSON object", errInvalidRequest)
	}
	decoder := json.NewDecoder(bytes.NewReader(trimmed))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(destination); err != nil {
		return fmt.Errorf("%w: malformed JSON: %v", errInvalidRequest, err)
	}
	var trailing any
	if err := decoder.Decode(&trailing); !errors.Is(err, io.EOF) {
		return fmt.Errorf("%w: request body must contain exactly one JSON object", errInvalidRequest)
	}
	return nil
}

func apiDecodePhotoMutation(
	w http.ResponseWriter,
	r *http.Request,
	destination any,
) ([]byte, error) {
	if strings.HasPrefix(strings.ToLower(r.Header.Get("Content-Type")), "multipart/form-data") {
		r.Body = http.MaxBytesReader(w, r.Body, apiMaxPhotoImageBytes+(1<<20))
		if err := r.ParseMultipartForm(apiMaxPhotoImageBytes); err != nil {
			return nil, fmt.Errorf("%w: malformed multipart request: %v", errInvalidRequest, err)
		}
		file, header, err := r.FormFile("file")
		if errors.Is(err, http.ErrMissingFile) {
			file, header, err = r.FormFile("image")
		}
		if err != nil {
			return nil, fmt.Errorf("%w: multipart file is required", errInvalidRequest)
		}
		defer file.Close()
		image, err := io.ReadAll(io.LimitReader(file, apiMaxPhotoImageBytes+1))
		if err != nil {
			return nil, fmt.Errorf("%w: read multipart image: %v", errInvalidRequest, err)
		}
		if len(image) == 0 || len(image) > apiMaxPhotoImageBytes {
			return nil, fmt.Errorf("%w: image size is invalid", errInvalidRequest)
		}
		detectedMIME := strings.ToLower(http.DetectContentType(image))
		if !validPhotoMIME(detectedMIME) {
			return nil, fmt.Errorf("%w: unsupported image type %q", errInvalidRequest, detectedMIME)
		}
		declaredMIME := strings.ToLower(strings.TrimSpace(r.FormValue("mimeType")))
		if declaredMIME == "" {
			declaredMIME = strings.ToLower(strings.TrimSpace(header.Header.Get("Content-Type")))
		}
		if declaredMIME != "" &&
			declaredMIME != "application/octet-stream" &&
			!validPhotoMIME(declaredMIME) {
			return nil, fmt.Errorf("%w: unsupported declared image type", errInvalidRequest)
		}
		switch target := destination.(type) {
		case *photoOcrRequest:
			target.MimeType = detectedMIME
		case *photoAnalyzeRequest:
			target.MimeType = detectedMIME
			target.ClientOCRText = strings.TrimSpace(r.FormValue("clientOcrText"))
		case *photoAnswerRequest:
			target.JudgeSessionID = strings.TrimSpace(r.FormValue("judgeSessionId"))
			target.MimeType = detectedMIME
			target.ClientOCRText = strings.TrimSpace(r.FormValue("clientOcrText"))
		default:
			return nil, fmt.Errorf("%w: unsupported photo request", errInvalidRequest)
		}
		return image, nil
	}

	if err := apiDecodePhotoJSONObject(w, r, destination); err != nil {
		return nil, err
	}
	switch payload := destination.(type) {
	case *photoOcrRequest:
		image, err := apiDecodePhotoImage("", payload.ImageBase64, "")
		if err != nil {
			return nil, err
		}
		if len(image) > 0 && strings.TrimSpace(payload.MimeType) == "" {
			detected := strings.ToLower(http.DetectContentType(image))
			if validPhotoMIME(detected) {
				payload.MimeType = detected
			} else {
				payload.MimeType = "image/jpeg"
			}
		}
		return image, nil
	case *photoAnalyzeRequest:
		image, err := apiDecodePhotoImage(
			payload.FileRef,
			payload.ImageBase64,
			payload.ClientOCRText,
		)
		if err != nil {
			return nil, err
		}
		if len(image) > 0 && strings.TrimSpace(payload.MimeType) == "" {
			detected := strings.ToLower(http.DetectContentType(image))
			if validPhotoMIME(detected) {
				payload.MimeType = detected
			} else {
				payload.MimeType = "image/jpeg"
			}
		}
		return image, nil
	case *photoAnswerRequest:
		image, err := apiDecodePhotoImage(
			payload.FileRef,
			payload.ImageBase64,
			payload.ClientOCRText,
		)
		if err != nil {
			return nil, err
		}
		if len(image) > 0 && strings.TrimSpace(payload.MimeType) == "" {
			detected := strings.ToLower(http.DetectContentType(image))
			if validPhotoMIME(detected) {
				payload.MimeType = detected
			} else {
				payload.MimeType = "image/jpeg"
			}
		}
		return image, nil
	default:
		return nil, fmt.Errorf("%w: unsupported photo request", errInvalidRequest)
	}
}

func validPhotoMIME(value string) bool {
	switch strings.ToLower(strings.TrimSpace(value)) {
	case "image/jpeg", "image/png", "image/webp":
		return true
	default:
		return false
	}
}

func apiDecodePhotoImage(fileRef, imageBase64, clientOCRText string) ([]byte, error) {
	fileRef = strings.TrimSpace(fileRef)
	imageBase64 = strings.TrimSpace(imageBase64)
	if fileRef == "" && imageBase64 == "" && strings.TrimSpace(clientOCRText) != "" {
		return nil, nil
	}
	if fileRef != "" {
		if imageBase64 != "" {
			return nil, fmt.Errorf("%w: provide either fileRef or imageBase64", errInvalidRequest)
		}
		return nil, errPhotoFileStorageUnavailable
	}
	if imageBase64 == "" {
		return nil, errPhotoImageRequired
	}
	decoded, err := base64.StdEncoding.DecodeString(imageBase64)
	if err != nil {
		decoded, err = base64.RawStdEncoding.DecodeString(imageBase64)
	}
	if err != nil || len(decoded) == 0 {
		return nil, fmt.Errorf("%w: imageBase64 is not valid base64", errInvalidRequest)
	}
	return decoded, nil
}

func apiWritePhotoReciteInputError(w http.ResponseWriter, r *http.Request, err error) {
	switch {
	case errors.Is(err, errPhotoFileStorageUnavailable):
		apiWriteProblem(w, r, http.StatusBadRequest, apiCodeInvalid, "file storage is not configured; provide imageBase64")
	case errors.Is(err, errPhotoImageRequired):
		apiWriteProblem(w, r, http.StatusBadRequest, apiCodeInvalid, "imageBase64 is required when file storage is not configured")
	default:
		apiWritePhotoReciteError(w, r, err)
	}
}

func apiWritePhotoReciteError(w http.ResponseWriter, r *http.Request, err error) {
	problem, ok := apiClassifyPhotoReciteError(err)
	if !ok {
		apiWriteError(w, r, err)
		return
	}
	apiWriteProblem(w, r, problem.status, problem.code, problem.message)
}

func apiClassifyPhotoReciteError(err error) (apiProblem, bool) {
	switch {
	case errors.Is(err, errUnauthenticated),
		errors.Is(err, photo.ErrInvalidActorID),
		errors.Is(err, recite.ErrInvalidActorID):
		return apiProblem{status: http.StatusUnauthorized, code: apiCodeUnauthenticated, message: "authentication required"}, true
	case errors.Is(err, errInvalidRequest),
		errors.Is(err, photo.ErrInvalidInput),
		errors.Is(err, photo.ErrInvalidIdempotencyKey),
		errors.Is(err, photo.ErrInvalidRequestID),
		errors.Is(err, photo.ErrInvalidImage),
		errors.Is(err, photo.ErrInvalidAIResult),
		errors.Is(err, photo.ErrInvalidJudgeSessionID),
		errors.Is(err, recite.ErrInvalidArticleID),
		errors.Is(err, recite.ErrInvalidSessionID),
		errors.Is(err, recite.ErrInvalidInput),
		errors.Is(err, recite.ErrInvalidSource),
		errors.Is(err, recite.ErrInvalidASRResult),
		errors.Is(err, recite.ErrInvalidAccuracy),
		errors.Is(err, recite.ErrInvalidIdempotencyKey),
		errors.Is(err, recite.ErrArticleReadOnly):
		return apiProblem{status: http.StatusBadRequest, code: apiCodeInvalid, message: "invalid request or business rule violation"}, true
	case errors.Is(err, recite.ErrArticleNotFound),
		errors.Is(err, recite.ErrSessionNotFound):
		return apiProblem{status: http.StatusNotFound, code: apiCodeNotFound, message: "resource not found"}, true
	case errors.Is(err, photo.ErrNoActiveSpace),
		errors.Is(err, photo.ErrInvalidSpaceID),
		errors.Is(err, recite.ErrNoActiveSpace),
		errors.Is(err, recite.ErrInvalidSpaceID):
		return apiProblem{status: http.StatusConflict, code: apiCodeNoActiveSpace, message: "no active learning space"}, true
	case errors.Is(err, photo.ErrIdempotencyConflict),
		errors.Is(err, photo.ErrPhotoConflict),
		errors.Is(err, recite.ErrIdempotencyConflict),
		errors.Is(err, recite.ErrArticleConflict),
		errors.Is(err, recite.ErrRecordConflict),
		errors.Is(err, recite.ErrCheckAlreadyConfirmed),
		errors.Is(err, recite.ErrCheckCancelled),
		errors.Is(err, recite.ErrSessionNotFinished):
		return apiProblem{status: http.StatusConflict, code: apiCodeIdempotencyConflict, message: "request conflict"}, true
	case errors.Is(err, photo.ErrIdempotencyInProgress),
		errors.Is(err, photo.ErrJudgeSessionBusy),
		errors.Is(err, recite.ErrSessionBusy):
		return apiProblem{status: http.StatusConflict, code: apiCodeOperationRunning, message: "the same operation is still in progress"}, true
	case errors.Is(err, photo.ErrReferenceExpired):
		return apiProblem{status: http.StatusConflict, code: apiCodeJudgeSessionExpired, message: "temporary reference expired; solve the question again"}, true
	case errors.Is(err, photo.ErrJudgeSessionNotFound),
		errors.Is(err, photo.ErrJudgeSessionExpired),
		errors.Is(err, photo.ErrJudgeSessionUnavailable),
		errors.Is(err, recite.ErrSessionExpired):
		return apiProblem{status: http.StatusConflict, code: apiCodeJudgeSessionExpired, message: "session is expired, unavailable, or already completed"}, true
	default:
		return apiProblem{}, false
	}
}

func apiReciteArticleListOptions(r *http.Request) (recite.ArticleListOptions, error) {
	offset, err := apiOptionalQueryInt(r, "offset")
	if err != nil {
		return recite.ArticleListOptions{}, err
	}
	limit, err := apiOptionalQueryInt(r, "limit")
	if err != nil {
		return recite.ArticleListOptions{}, err
	}
	if size, sizeErr := apiOptionalQueryInt(r, "size"); sizeErr != nil {
		return recite.ArticleListOptions{}, sizeErr
	} else if size > 0 && limit == 0 {
		limit = size
	}
	if pageNum, pageErr := apiOptionalQueryInt(r, "page"); pageErr != nil {
		return recite.ArticleListOptions{}, pageErr
	} else if pageNum > 0 && offset == 0 {
		effectiveSize := limit
		if effectiveSize <= 0 {
			effectiveSize = recite.DefaultArticlePageSize
		}
		offset = (pageNum - 1) * effectiveSize
	}
	return recite.ArticleListOptions{Offset: offset, Limit: limit}, nil
}

func apiOptionalQueryInt(r *http.Request, name string) (int, error) {
	values, present := r.URL.Query()[name]
	if !present {
		return 0, nil
	}
	if len(values) != 1 || strings.TrimSpace(values[0]) == "" {
		return 0, fmt.Errorf("%w: %s must be one non-negative integer", errInvalidRequest, name)
	}
	value, err := strconv.Atoi(strings.TrimSpace(values[0]))
	if err != nil || value < 0 {
		return 0, fmt.Errorf("%w: %s must be one non-negative integer", errInvalidRequest, name)
	}
	return value, nil
}

func toPhotoSolveDTO(result photo.SolveResult) photoSolveDTO {
	return photoSolveDTO{
		Mode:            string(result.Mode),
		ProblemRecordID: result.ProblemRecordID,
		JudgeSessionID:  result.JudgeSessionID,
		QuestionText:    result.QuestionText,
		Solution: photoSolutionDTO{
			Answer:        result.Solution.Answer,
			Analysis:      result.Solution.Analysis,
			KnowledgeTags: apiNonNilStrings(result.Solution.KnowledgeTags),
		},
		ExpiresAt:    apiFormatTime(result.ExpiresAt),
		ResultSource: string(result.ResultSource),
	}
}

func toPhotoJudgeDTO(result photo.JudgeResult) photoJudgeDTO {
	return photoJudgeDTO{
		Mode:            string(result.Mode),
		ProblemRecordID: result.ProblemRecordID,
		JudgeSessionID:  result.JudgeSessionID,
		IsCorrect:       result.IsCorrect,
		Score:           result.Score,
		ErrorType:       result.ErrorType,
		Explanation:     result.Explanation,
		Analysis:        result.Analysis,
		KnowledgeTags:   apiNonNilStrings(result.KnowledgeTags),
		ResultSource:    string(result.ResultSource),
	}
}

func toReciteArticleDTO(item recite.Article) reciteArticleDTO {
	return reciteArticleDTO{
		PublicID:         item.PublicID,
		Title:            item.Title,
		Content:          item.Content,
		SourceType:       string(item.SourceType),
		SourceMaterialID: item.SourceMaterialID,
		SourceSectionID:  item.SourceSectionID,
		IsBuiltin:        item.IsBuiltin,
		CreatedAt:        apiFormatTime(item.CreatedAt),
		UpdatedAt:        apiFormatTime(item.UpdatedAt),
	}
}

func toReciteArticlePageDTO(page recite.ArticlePage) reciteArticlePageDTO {
	items := make([]reciteArticleDTO, 0, len(page.Items))
	for _, item := range page.Items {
		items = append(items, toReciteArticleDTO(item))
	}
	effectiveLimit := page.Limit
	if effectiveLimit <= 0 {
		effectiveLimit = recite.DefaultArticlePageSize
	}
	pageIndex := (page.Offset / effectiveLimit) + 1
	totalEstimate := page.Offset + len(items)
	if page.HasMore {
		totalEstimate++
	}
	return reciteArticlePageDTO{
		Items:   items,
		Page:    pageIndex,
		Size:    effectiveLimit,
		Total:   totalEstimate,
		HasNext: page.HasMore,
		Offset:  page.Offset,
		Limit:   page.Limit,
		HasMore: page.HasMore,
	}
}

func toReciteCheckSessionDTO(session recite.CheckSession) reciteCheckSessionDTO {
	return reciteCheckSessionDTO{
		SessionID:       session.SessionID,
		ArticlePublicID: session.ArticlePublicID,
		ArticleTitle:    session.ArticleTitle,
		TargetText:      session.TargetText,
		StartedAt:       apiFormatTime(session.StartedAt),
		ExpiresAt:       apiFormatTime(session.ExpiresAt),
	}
}

func toReciteCheckResultDTO(result recite.CheckResult) reciteCheckResultDTO {
	return reciteCheckResultDTO{
		SessionID:          result.SessionID,
		ArticlePublicID:    result.ArticlePublicID,
		ArticleTitle:       result.ArticleTitle,
		TargetText:         result.TargetText,
		ASRText:            result.ASRText,
		NormalizedASRText:  result.NormalizedASRText,
		ASRConfidence:      result.ASRConfidence,
		Accuracy:           result.Accuracy,
		MissingWords:       apiNonNilStrings(result.MissingWords),
		WrongWords:         apiNonNilStrings(result.WrongWords),
		LowConfidenceWords: apiNonNilStrings(result.LowConfidenceWords),
		Suggestion:         result.Suggestion,
		LowAccuracy:        result.LowAccuracy,
		ComparisonVersion:  result.ComparisonVersion,
		SuggestionSource:   string(result.SuggestionSource),
		SuggestedActions:   apiReciteSuggestedActions(result.LowAccuracy),
		FinishedAt:         apiFormatTime(result.FinishedAt),
	}
}

func toReciteRecordDTO(record recite.Record) reciteRecordDTO {
	return reciteRecordDTO{
		RecordID:           record.PublicID,
		ArticlePublicID:    record.ArticlePublicID,
		SessionID:          record.SessionID,
		ArticleTitle:       record.ArticleTitle,
		TargetText:         record.TargetText,
		ASRText:            record.ASRText,
		NormalizedASRText:  record.NormalizedASRText,
		ASRConfidence:      record.ASRConfidence,
		Accuracy:           record.Accuracy,
		MissingWords:       apiNonNilStrings(record.MissingWords),
		WrongWords:         apiNonNilStrings(record.WrongWords),
		LowConfidenceWords: apiNonNilStrings(record.LowConfidenceWords),
		Suggestion:         record.Suggestion,
		LowAccuracy:        record.LowAccuracy,
		ComparisonVersion:  record.ComparisonVersion,
		SuggestionSource:   string(record.SuggestionSource),
		SuggestedActions:   apiReciteSuggestedActions(record.LowAccuracy),
		CreatedAt:          apiFormatTime(record.CreatedAt),
	}
}

func apiReciteSuggestedActions(lowAccuracy bool) []reciteSuggestedActionDTO {
	if !lowAccuracy {
		return []reciteSuggestedActionDTO{}
	}
	return []reciteSuggestedActionDTO{
		{Type: "ADD_TO_WRONGBOOK", Label: "加入错题本"},
		{Type: "GENERATE_RECOMMENDATION", Label: "生成推荐"},
	}
}

func apiNonNilStrings(values []string) []string {
	if len(values) == 0 {
		return []string{}
	}
	return append([]string{}, values...)
}
