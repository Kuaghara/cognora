package httptransport

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/photo"
	"github.com/Kuaghara/complection/business-api/internal/recite"
	"github.com/Kuaghara/complection/business-api/internal/security"
)

type fakePhotoRouteService struct {
	solveResult photo.SolveResult
	judgeResult photo.JudgeResult
	solveErr    error
	judgeErr    error

	solveCalls int
	judgeCalls int
	lastSolve  photo.SolveInput
	lastJudge  photo.JudgeInput
}

func (f *fakePhotoRouteService) Solve(_ context.Context, input photo.SolveInput) (photo.SolveResult, error) {
	f.solveCalls++
	f.lastSolve = input
	return f.solveResult, f.solveErr
}

func (f *fakePhotoRouteService) Judge(_ context.Context, input photo.JudgeInput) (photo.JudgeResult, error) {
	f.judgeCalls++
	f.lastJudge = input
	return f.judgeResult, f.judgeErr
}

func (f *fakePhotoRouteService) SolveStream(
	ctx context.Context,
	input photo.SolveInput,
	emit photo.StreamEmitter,
) (photo.SolveResult, error) {
	if err := emit(photo.StreamEvent{Event: "progress", Stage: "ocr"}); err != nil {
		return photo.SolveResult{}, err
	}
	if err := emit(photo.StreamEvent{
		Event: "delta",
		Stage: "answer",
		Field: "analysis",
		Delta: "1+1=2",
	}); err != nil {
		return photo.SolveResult{}, err
	}
	return f.Solve(ctx, input)
}

func (f *fakePhotoRouteService) JudgeStream(
	ctx context.Context,
	input photo.JudgeInput,
	emit photo.StreamEmitter,
) (photo.JudgeResult, error) {
	if err := emit(photo.StreamEvent{Event: "progress", Stage: "judge"}); err != nil {
		return photo.JudgeResult{}, err
	}
	return f.Judge(ctx, input)
}

type fakeReciteRouteService struct {
	articlePage  recite.ArticlePage
	article      recite.Article
	checkSession recite.CheckSession
	checkResult  recite.CheckResult
	record       recite.Record

	listErr    error
	createErr  error
	updateErr  error
	deleteErr  error
	startErr   error
	finishErr  error
	confirmErr error
	cancelErr  error

	listCalls       int
	createCalls     int
	updateCalls     int
	deleteCalls     int
	startCalls      int
	finishCalls     int
	confirmCalls    int
	cancelCalls     int
	lastActor       string
	lastArticleID   string
	lastSessionID   string
	lastIdempotency string
	lastTranscript  recite.ASRResult
	lastListOptions recite.ArticleListOptions
	lastCreateInput recite.CreateArticleInput
	lastUpdateInput recite.UpdateArticleInput
}

func (f *fakeReciteRouteService) ListArticles(
	_ context.Context,
	actorUserID string,
	options recite.ArticleListOptions,
) (recite.ArticlePage, error) {
	f.listCalls++
	f.lastActor = actorUserID
	f.lastListOptions = options
	return f.articlePage, f.listErr
}

func (f *fakeReciteRouteService) CreateArticle(
	_ context.Context,
	actorUserID string,
	input recite.CreateArticleInput,
) (recite.Article, error) {
	f.createCalls++
	f.lastActor = actorUserID
	f.lastCreateInput = input
	return f.article, f.createErr
}

func (f *fakeReciteRouteService) UpdateArticle(
	_ context.Context,
	actorUserID, articlePublicID string,
	input recite.UpdateArticleInput,
) (recite.Article, error) {
	f.updateCalls++
	f.lastActor = actorUserID
	f.lastArticleID = articlePublicID
	f.lastUpdateInput = input
	return f.article, f.updateErr
}

func (f *fakeReciteRouteService) DeleteArticle(_ context.Context, actorUserID, articlePublicID string) error {
	f.deleteCalls++
	f.lastActor = actorUserID
	f.lastArticleID = articlePublicID
	return f.deleteErr
}

func (f *fakeReciteRouteService) StartCheck(
	_ context.Context,
	actorUserID, articlePublicID string,
) (recite.CheckSession, error) {
	f.startCalls++
	f.lastActor = actorUserID
	f.lastArticleID = articlePublicID
	return f.checkSession, f.startErr
}

func (f *fakeReciteRouteService) FinishCheck(
	_ context.Context,
	actorUserID, sessionID string,
) (recite.CheckResult, error) {
	f.finishCalls++
	f.lastActor = actorUserID
	f.lastSessionID = sessionID
	return f.checkResult, f.finishErr
}

func (f *fakeReciteRouteService) FinishCheckStream(
	ctx context.Context,
	actorUserID, sessionID string,
	emit recite.StreamEmitter,
) (recite.CheckResult, error) {
	if err := emit(recite.StreamEvent{Event: "progress", Stage: "comparison"}); err != nil {
		return recite.CheckResult{}, err
	}
	if err := emit(recite.StreamEvent{
		Event: "delta",
		Stage: "review",
		Field: "suggestion",
		Delta: "注意语气停顿",
	}); err != nil {
		return recite.CheckResult{}, err
	}
	return f.FinishCheck(ctx, actorUserID, sessionID)
}

func (f *fakeReciteRouteService) SubmitTranscript(
	_ context.Context,
	actorUserID, sessionID string,
	result recite.ASRResult,
) error {
	f.lastActor = actorUserID
	f.lastSessionID = sessionID
	f.lastTranscript = result
	return f.finishErr
}

func (f *fakeReciteRouteService) ReviewText(
	_ context.Context,
	actorUserID string,
	_ string,
	_ string,
	_ float64,
) (recite.CheckResult, error) {
	f.lastActor = actorUserID
	return f.checkResult, f.finishErr
}

func (f *fakeReciteRouteService) ConfirmCheck(
	_ context.Context,
	actorUserID, sessionID, idempotencyKey string,
) (recite.Record, error) {
	f.confirmCalls++
	f.lastActor = actorUserID
	f.lastSessionID = sessionID
	f.lastIdempotency = idempotencyKey
	return f.record, f.confirmErr
}

func (f *fakeReciteRouteService) CancelCheck(_ context.Context, actorUserID, sessionID string) error {
	f.cancelCalls++
	f.lastActor = actorUserID
	f.lastSessionID = sessionID
	return f.cancelErr
}

func TestPhotoRoutesUseBearerAndInjectIdempotency(t *testing.T) {
	expiresAt := time.Date(2026, 11, 21, 9, 30, 0, 0, time.UTC)
	photos := &fakePhotoRouteService{
		solveResult: photo.SolveResult{
			Mode:            photo.ModeSolve,
			ProblemRecordID: "problem-1",
			JudgeSessionID:  "session-1",
			QuestionText:    "求 1+1",
			Solution: photo.Solution{
				Answer:        "2",
				Analysis:      "1+1=2",
				KnowledgeTags: []string{"加法"},
			},
			ExpiresAt:    expiresAt,
			ResultSource: photo.ResultSourceServerAI,
		},
		judgeResult: photo.JudgeResult{
			Mode:            photo.ModeJudge,
			ProblemRecordID: "problem-1",
			JudgeSessionID:  "session-1",
			IsCorrect:       true,
			Score:           100,
			Explanation:     "计算正确",
			KnowledgeTags:   []string{"加法"},
			ResultSource:    photo.ResultSourceServerAI,
		},
	}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	handler := apiNewPhotoReciteTestRouter(t, photos, nil, verifier)

	questionBody := `{"imageBase64":"aW1hZ2UtYnl0ZXM=","mimeType":"image/png","clientOcrText":"1+1"}`
	question := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/analyze/photo/question?userId=usr_attacker",
		questionBody,
		"access-token",
		"photo-q-1",
		"req-photo-question",
	)
	questionEnvelope := apiAssertCode(t, question, http.StatusOK, apiCodeOK)
	var solveDTO photoSolveDTO
	if err := json.Unmarshal(questionEnvelope.Data, &solveDTO); err != nil {
		t.Fatalf("decode solve DTO: %v", err)
	}
	if solveDTO.Mode != "SOLVE" || solveDTO.Solution.Answer != "2" ||
		len(solveDTO.Solution.KnowledgeTags) != 1 {
		t.Fatalf("unexpected solve DTO: %+v", solveDTO)
	}
	if photos.lastSolve.ActorUserID != "usr_token" ||
		photos.lastSolve.IdempotencyKey != "photo-q-1" ||
		photos.lastSolve.RequestID != "req-photo-question" ||
		photos.lastSolve.MimeType != "image/png" ||
		photos.lastSolve.ClientOCRText != "1+1" ||
		string(photos.lastSolve.Image) != "image-bytes" {
		t.Fatalf("solve input = %+v", photos.lastSolve)
	}
	if verifier.lastToken != "access-token" {
		t.Fatalf("verified token = %q", verifier.lastToken)
	}

	answerBody := `{"judgeSessionId":"session-1","imageBase64":"YW5zd2Vy","mimeType":"image/jpeg"}`
	answer := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/analyze/photo/answer",
		answerBody,
		"access-token",
		"photo-a-1",
		"req-photo-answer",
	)
	answerEnvelope := apiAssertCode(t, answer, http.StatusOK, apiCodeOK)
	var judgeDTO photoJudgeDTO
	if err := json.Unmarshal(answerEnvelope.Data, &judgeDTO); err != nil {
		t.Fatalf("decode judge DTO: %v", err)
	}
	if judgeDTO.Mode != "JUDGE" || !judgeDTO.IsCorrect || judgeDTO.Score != 100 {
		t.Fatalf("unexpected judge DTO: %+v", judgeDTO)
	}
	if photos.lastJudge.ActorUserID != "usr_token" ||
		photos.lastJudge.JudgeSessionID != "session-1" ||
		photos.lastJudge.IdempotencyKey != "photo-a-1" ||
		string(photos.lastJudge.Image) != "answer" {
		t.Fatalf("judge input = %+v", photos.lastJudge)
	}
}

func TestPhotoRoutesRequireBearerAndExplainUnconfiguredFileStorage(t *testing.T) {
	photos := &fakePhotoRouteService{}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	handler := apiNewPhotoReciteTestRouter(t, photos, nil, verifier)

	unauthenticated := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/analyze/photo/question",
		`{"imageBase64":"aW1hZ2U=","mimeType":"image/png"}`,
		"",
		"photo-q-1",
		"",
	)
	apiAssertCode(t, unauthenticated, http.StatusUnauthorized, apiCodeUnauthenticated)
	if photos.solveCalls != 0 {
		t.Fatalf("solve calls = %d, want 0", photos.solveCalls)
	}

	fileReference := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/analyze/photo/question",
		`{"fileRef":"uploads/question.png","mimeType":"image/png"}`,
		"access-token",
		"photo-q-2",
		"",
	)
	envelope := apiAssertCode(t, fileReference, http.StatusBadRequest, apiCodeInvalid)
	if !strings.Contains(envelope.Message, "file storage is not configured") {
		t.Fatalf("message = %q, want explicit file storage error", envelope.Message)
	}
	if photos.solveCalls != 0 {
		t.Fatalf("solve calls = %d, want 0", photos.solveCalls)
	}
}

func TestPhotoQuestionAcceptsMultipartImage(t *testing.T) {
	photos := &fakePhotoRouteService{}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	handler := apiNewPhotoReciteTestRouter(t, photos, nil, verifier)
	body := &bytes.Buffer{}
	writer := multipart.NewWriter(body)
	part, err := writer.CreateFormFile("file", "question.png")
	if err != nil {
		t.Fatalf("CreateFormFile() error = %v", err)
	}
	pngBytes, err := base64.StdEncoding.DecodeString(
		"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Y9Zl1sAAAAASUVORK5CYII=",
	)
	if err != nil {
		t.Fatalf("decode PNG fixture: %v", err)
	}
	if _, err := part.Write(pngBytes); err != nil {
		t.Fatalf("write multipart image: %v", err)
	}
	if err := writer.WriteField("clientOcrText", "1+1"); err != nil {
		t.Fatalf("write OCR field: %v", err)
	}
	if err := writer.Close(); err != nil {
		t.Fatalf("close multipart writer: %v", err)
	}
	probeRequest := httptest.NewRequest(
		http.MethodPost,
		"/api/analyze/photo/question",
		bytes.NewReader(body.Bytes()),
	)
	probeRequest.Header.Set("Content-Type", writer.FormDataContentType())
	var probePayload photoAnalyzeRequest
	if _, probeErr := apiDecodePhotoMutation(
		httptest.NewRecorder(),
		probeRequest,
		&probePayload,
	); probeErr != nil {
		t.Fatalf("multipart decode failed: %v", probeErr)
	}

	request := httptest.NewRequest(
		http.MethodPost,
		"/api/analyze/photo/question",
		body,
	)
	request.Header.Set("Content-Type", writer.FormDataContentType())
	request.Header.Set("Authorization", "Bearer access-token")
	request.Header.Set("Idempotency-Key", "photo-multipart-1")
	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, request)

	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d; body=%s", recorder.Code, recorder.Body.String())
	}
	if photos.solveCalls != 1 ||
		photos.lastSolve.MimeType != "image/png" ||
		!bytes.Equal(photos.lastSolve.Image, pngBytes) ||
		photos.lastSolve.ClientOCRText != "1+1" {
		t.Fatalf("solve input = %+v", photos.lastSolve)
	}
}

func TestPhotoRouteErrorMappings(t *testing.T) {
	tests := []struct {
		name       string
		err        error
		wantStatus int
		wantCode   int
	}{
		{name: "invalid", err: photo.ErrInvalidInput, wantStatus: http.StatusBadRequest, wantCode: apiCodeInvalid},
		{name: "no active space", err: photo.ErrNoActiveSpace, wantStatus: http.StatusConflict, wantCode: apiCodeNoActiveSpace},
		{name: "idempotency conflict", err: photo.ErrIdempotencyConflict, wantStatus: http.StatusConflict, wantCode: apiCodeIdempotencyConflict},
		{name: "operation running", err: photo.ErrIdempotencyInProgress, wantStatus: http.StatusConflict, wantCode: apiCodeOperationRunning},
		{name: "judge expired", err: photo.ErrJudgeSessionExpired, wantStatus: http.StatusConflict, wantCode: apiCodeJudgeSessionExpired},
		{name: "reference expired", err: photo.ErrReferenceExpired, wantStatus: http.StatusConflict, wantCode: apiCodeJudgeSessionExpired},
		{name: "judge unavailable", err: photo.ErrJudgeSessionNotFound, wantStatus: http.StatusConflict, wantCode: apiCodeJudgeSessionExpired},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			photos := &fakePhotoRouteService{solveErr: test.err}
			verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
			handler := apiNewPhotoReciteTestRouter(t, photos, nil, verifier)
			response := apiPerformPhotoReciteRequest(
				t,
				handler,
				http.MethodPost,
				"/api/analyze/photo/question",
				`{"imageBase64":"aW1hZ2U=","mimeType":"image/png"}`,
				"access-token",
				"photo-q-1",
				"",
			)
			apiAssertCode(t, response, test.wantStatus, test.wantCode)
		})
	}
}

func TestReciteArticleCRUDRoutesUseAuthenticatedPrincipal(t *testing.T) {
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	article := recite.Article{
		PublicID:   "ARTICLE1",
		Title:      "岳阳楼记",
		Content:    "先天下之忧而忧",
		SourceType: recite.SourceManual,
		CreatedAt:  now,
		UpdatedAt:  now,
	}
	recites := &fakeReciteRouteService{
		articlePage: recite.ArticlePage{
			Items:   []recite.Article{article},
			Offset:  2,
			Limit:   5,
			HasMore: true,
		},
		article: article,
	}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	handler := apiNewPhotoReciteTestRouter(t, nil, recites, verifier)

	list := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodGet,
		"/api/recite/articles?offset=2&limit=5&userId=usr_attacker",
		"",
		"access-token",
		"",
		"",
	)
	listEnvelope := apiAssertCode(t, list, http.StatusOK, apiCodeOK)
	if strings.Contains(string(listEnvelope.Data), `"userId"`) || strings.Contains(string(listEnvelope.Data), `"spaceId"`) {
		t.Fatalf("article response leaked internal ownership: %s", listEnvelope.Data)
	}
	if recites.lastActor != "usr_token" || recites.lastListOptions.Offset != 2 || recites.lastListOptions.Limit != 5 {
		t.Fatalf("list actor/options = %q/%+v", recites.lastActor, recites.lastListOptions)
	}

	create := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/recite/articles",
		`{"title":"岳阳楼记","content":"先天下之忧而忧","sourceType":"MANUAL"}`,
		"access-token",
		"",
		"",
	)
	apiAssertCode(t, create, http.StatusOK, apiCodeOK)
	if recites.lastActor != "usr_token" || recites.lastCreateInput.Title != "岳阳楼记" {
		t.Fatalf("create actor/input = %q/%+v", recites.lastActor, recites.lastCreateInput)
	}

	update := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPut,
		"/api/recite/articles/ARTICLE1",
		`{"title":"新标题"}`,
		"access-token",
		"",
		"",
	)
	apiAssertCode(t, update, http.StatusOK, apiCodeOK)
	if recites.lastArticleID != "ARTICLE1" || recites.lastUpdateInput.Title == nil ||
		*recites.lastUpdateInput.Title != "新标题" {
		t.Fatalf("update article/input = %q/%+v", recites.lastArticleID, recites.lastUpdateInput)
	}

	deleted := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodDelete,
		"/api/recite/articles/ARTICLE1",
		"",
		"access-token",
		"",
		"",
	)
	apiAssertCode(t, deleted, http.StatusOK, apiCodeOK)
	if recites.deleteCalls != 1 || recites.lastArticleID != "ARTICLE1" {
		t.Fatalf("delete calls/article = %d/%q", recites.deleteCalls, recites.lastArticleID)
	}
}

func TestReciteCheckLifecycleInjectionsAndDTOs(t *testing.T) {
	now := time.Date(2026, 11, 21, 11, 0, 0, 0, time.UTC)
	confidence := 0.92
	recites := &fakeReciteRouteService{
		checkSession: recite.CheckSession{
			SessionID:       "SESSION1",
			ArticlePublicID: "ARTICLE1",
			ArticleTitle:    "岳阳楼记",
			TargetText:      "先天下之忧而忧",
			StartedAt:       now,
			ExpiresAt:       now.Add(30 * time.Minute),
		},
		checkResult: recite.CheckResult{
			SessionID:          "SESSION1",
			ArticlePublicID:    "ARTICLE1",
			ArticleTitle:       "岳阳楼记",
			TargetText:         "先天下之忧而忧",
			ASRText:            "先天下之忧而忧",
			NormalizedASRText:  "先天下之忧而忧",
			ASRConfidence:      confidence,
			Accuracy:           92.5,
			MissingWords:       []string{},
			WrongWords:         []string{"示例"},
			LowConfidenceWords: []string{},
			Suggestion:         "注意固定搭配",
			LowAccuracy:        false,
			ComparisonVersion:  recite.ComparisonVersion,
			SuggestionSource:   recite.SuggestionHybrid,
			FinishedAt:         now,
		},
		record: recite.Record{
			PublicID:           "RECORD1",
			UserID:             "usr_token",
			SpaceID:            "space-internal",
			ArticlePublicID:    "ARTICLE1",
			SessionID:          "SESSION1",
			IdempotencyKeyHash: "must-not-leak",
			RequestHash:        "must-not-leak",
			ArticleTitle:       "岳阳楼记",
			TargetText:         "先天下之忧而忧",
			ASRText:            "先天下之忧而忧",
			NormalizedASRText:  "先天下之忧而忧",
			ASRConfidence:      &confidence,
			Accuracy:           92.5,
			MissingWords:       []string{},
			WrongWords:         []string{"示例"},
			LowConfidenceWords: []string{},
			Suggestion:         "注意固定搭配",
			ComparisonVersion:  recite.ComparisonVersion,
			SuggestionSource:   recite.SuggestionHybrid,
			CreatedAt:          now,
		},
	}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	handler := apiNewPhotoReciteTestRouter(t, nil, recites, verifier)

	start := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/recite/articles/ARTICLE1/checks",
		"",
		"access-token",
		"",
		"",
	)
	startEnvelope := apiAssertCode(t, start, http.StatusOK, apiCodeOK)
	if strings.Contains(string(startEnvelope.Data), `"userId"`) || strings.Contains(string(startEnvelope.Data), `"spaceId"`) {
		t.Fatalf("check session leaked ownership: %s", startEnvelope.Data)
	}

	finish := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/recite/checks/SESSION1/finish",
		"",
		"access-token",
		"",
		"",
	)
	finishEnvelope := apiAssertCode(t, finish, http.StatusOK, apiCodeOK)
	var resultDTO reciteCheckResultDTO
	if err := json.Unmarshal(finishEnvelope.Data, &resultDTO); err != nil {
		t.Fatalf("decode check result: %v", err)
	}
	if resultDTO.Accuracy != 92.5 || len(resultDTO.SuggestedActions) != 2 || resultDTO.MissingWords == nil {
		t.Fatalf("unexpected check result DTO: %+v", resultDTO)
	}

	missingKey := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/recite/checks/SESSION1/confirm",
		"",
		"access-token",
		"",
		"",
	)
	apiAssertCode(t, missingKey, http.StatusBadRequest, apiCodeInvalid)
	if recites.confirmCalls != 0 {
		t.Fatalf("confirm calls = %d, want 0 without idempotency key", recites.confirmCalls)
	}

	confirm := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/recite/checks/SESSION1/confirm",
		"",
		"access-token",
		"recite-confirm-1",
		"",
	)
	confirmEnvelope := apiAssertCode(t, confirm, http.StatusOK, apiCodeOK)
	if recites.lastActor != "usr_token" || recites.lastSessionID != "SESSION1" ||
		recites.lastIdempotency != "recite-confirm-1" {
		t.Fatalf("confirm actor/session/key = %q/%q/%q", recites.lastActor, recites.lastSessionID, recites.lastIdempotency)
	}
	rawRecord := string(confirmEnvelope.Data)
	if strings.Contains(rawRecord, `"userId"`) || strings.Contains(rawRecord, `"spaceId"`) ||
		strings.Contains(rawRecord, "must-not-leak") {
		t.Fatalf("confirmed record leaked internal fields: %s", rawRecord)
	}

	cancel := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/recite/checks/SESSION1/cancel",
		"",
		"access-token",
		"",
		"",
	)
	apiAssertCode(t, cancel, http.StatusOK, apiCodeOK)
	if recites.startCalls != 1 || recites.finishCalls != 1 || recites.confirmCalls != 1 || recites.cancelCalls != 1 {
		t.Fatalf(
			"lifecycle calls start/finish/confirm/cancel = %d/%d/%d/%d",
			recites.startCalls,
			recites.finishCalls,
			recites.confirmCalls,
			recites.cancelCalls,
		)
	}
}

func TestReciteRoutesAuthCrossUserAndErrorMappings(t *testing.T) {
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	recites := &fakeReciteRouteService{}
	handler := apiNewPhotoReciteTestRouter(t, nil, recites, verifier)

	unauthenticated := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/recite/checks/SESSION1/finish",
		"",
		"",
		"",
		"",
	)
	apiAssertCode(t, unauthenticated, http.StatusUnauthorized, apiCodeUnauthenticated)
	if recites.finishCalls != 0 {
		t.Fatalf("finish calls = %d, want 0", recites.finishCalls)
	}

	crossUser := &fakeReciteRouteService{finishErr: recite.ErrSessionNotFound}
	handler = apiNewPhotoReciteTestRouter(t, nil, crossUser, verifier)
	response := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/recite/checks/SESSION1/finish",
		"",
		"access-token",
		"",
		"",
	)
	apiAssertCode(t, response, http.StatusNotFound, apiCodeNotFound)

	tests := []struct {
		name       string
		err        error
		wantStatus int
		wantCode   int
	}{
		{name: "invalid", err: recite.ErrInvalidInput, wantStatus: http.StatusBadRequest, wantCode: apiCodeInvalid},
		{name: "no active space", err: recite.ErrNoActiveSpace, wantStatus: http.StatusConflict, wantCode: apiCodeNoActiveSpace},
		{name: "idempotency conflict", err: recite.ErrIdempotencyConflict, wantStatus: http.StatusConflict, wantCode: apiCodeIdempotencyConflict},
		{name: "session busy", err: recite.ErrSessionBusy, wantStatus: http.StatusConflict, wantCode: apiCodeOperationRunning},
		{name: "session expired", err: recite.ErrSessionExpired, wantStatus: http.StatusConflict, wantCode: apiCodeJudgeSessionExpired},
		{name: "not found", err: recite.ErrArticleNotFound, wantStatus: http.StatusNotFound, wantCode: apiCodeNotFound},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			service := &fakeReciteRouteService{startErr: test.err}
			handler := apiNewPhotoReciteTestRouter(t, nil, service, verifier)
			response := apiPerformPhotoReciteRequest(
				t,
				handler,
				http.MethodPost,
				"/api/recite/articles/ARTICLE1/checks",
				"",
				"access-token",
				"",
				"",
			)
			apiAssertCode(t, response, test.wantStatus, test.wantCode)
		})
	}
}

func TestReciteConfirmIdempotencyConflictReturns4092(t *testing.T) {
	recites := &fakeReciteRouteService{confirmErr: recite.ErrIdempotencyConflict}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	handler := apiNewPhotoReciteTestRouter(t, nil, recites, verifier)

	response := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/recite/checks/SESSION1/confirm",
		"",
		"access-token",
		"recite-confirm-conflict",
		"",
	)
	apiAssertCode(t, response, http.StatusConflict, apiCodeIdempotencyConflict)
	if recites.lastActor != "usr_token" || recites.lastIdempotency != "recite-confirm-conflict" {
		t.Fatalf("confirm actor/key = %q/%q", recites.lastActor, recites.lastIdempotency)
	}
}

func TestPhotoAndReciteStreamsRelayNativeEventsWithSingleTerminal(t *testing.T) {
	t.Run("photo", func(t *testing.T) {
		photos := &fakePhotoRouteService{
			solveResult: photo.SolveResult{
				Mode:            photo.ModeSolve,
				ProblemRecordID: "PROBLEM0000000000000000001",
				JudgeSessionID:  "SESSION00000000000000000001",
				QuestionText:    "求 1+1",
				Solution: photo.Solution{
					Answer:        "2",
					Analysis:      "1+1=2",
					KnowledgeTags: []string{"加法"},
				},
				ExpiresAt:    time.Date(2026, 11, 21, 10, 30, 0, 0, time.UTC),
				ResultSource: photo.ResultSourceServerAI,
			},
		}
		verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
		handler := apiNewPhotoReciteTestRouter(t, photos, nil, verifier)
		response := apiPerformPhotoReciteRequest(
			t,
			handler,
			http.MethodPost,
			"/api/analyze/photo/question/stream",
			`{"imageBase64":"aW1hZ2UtYnl0ZXM=","mimeType":"image/png","clientOcrText":"1+1"}`,
			"access-token",
			"photo-stream-key",
			"req-photo-stream",
		)
		apiAssertNativeSSE(t, response, "progress", "delta", "final", "done")
		if strings.Count(response.Body.String(), "event: final") != 1 ||
			strings.Contains(response.Body.String(), "event: error") {
			t.Fatalf("photo SSE terminal is not unique:\n%s", response.Body.String())
		}
	})

	t.Run("recite", func(t *testing.T) {
		recites := &fakeReciteRouteService{
			checkResult: recite.CheckResult{
				SessionID:          "SESSION00000000000000000001",
				ArticlePublicID:    "ARTICLE0000000000000000001",
				ArticleTitle:       "岳阳楼记",
				TargetText:         "先天下之忧而忧",
				ASRText:            transcriptForHTTPTest(),
				NormalizedASRText:  transcriptForHTTPTest(),
				ASRConfidence:      0.93,
				Accuracy:           90,
				MissingWords:       []string{},
				WrongWords:         []string{},
				LowConfidenceWords: []string{},
				Suggestion:         "注意语气停顿",
				ComparisonVersion:  recite.ComparisonVersion,
				SuggestionSource:   recite.SuggestionRule,
				FinishedAt:         time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC),
			},
		}
		verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
		handler := apiNewPhotoReciteTestRouter(t, nil, recites, verifier)
		response := apiPerformPhotoReciteRequest(
			t,
			handler,
			http.MethodPost,
			"/api/analyze/recite/SESSION00000000000000000001/result/stream",
			"",
			"access-token",
			"",
			"req-recite-stream",
		)
		apiAssertNativeSSE(t, response, "meta", "progress", "delta", "final", "done")
		if strings.Count(response.Body.String(), "event: final") != 1 ||
			strings.Contains(response.Body.String(), "event: error") {
			t.Fatalf("recite SSE terminal is not unique:\n%s", response.Body.String())
		}
		if !strings.Contains(response.Body.String(), `"module":"recite"`) ||
			!strings.Contains(response.Body.String(), `"lowConfidenceWords":[]`) ||
			!strings.Contains(response.Body.String(), `"suggestionSource":"RULE"`) ||
			!strings.Contains(response.Body.String(), `"suggestedActions"`) {
			t.Fatalf("recite SSE result lost contract fields:\n%s", response.Body.String())
		}
	})
}

func TestReciteResultStreamMapsCancelledToSingleTerminal(t *testing.T) {
	recites := &fakeReciteRouteService{finishErr: recite.ErrCheckCancelled}
	verifier := &fakeAccessTokenVerifier{claims: security.AccessTokenClaims{UserPublicID: "usr_token"}}
	handler := apiNewPhotoReciteTestRouter(t, nil, recites, verifier)
	response := apiPerformPhotoReciteRequest(
		t,
		handler,
		http.MethodPost,
		"/api/analyze/recite/SESSION00000000000000000001/result/stream",
		"",
		"access-token",
		"",
		"req-recite-cancelled",
	)

	apiAssertNativeSSE(t, response, "meta", "progress", "delta", "cancelled")
	body := response.Body.String()
	if strings.Count(body, "event: cancelled") != 1 ||
		strings.Contains(body, "event: error") ||
		strings.Contains(body, "event: final") ||
		strings.Contains(body, "event: done") {
		t.Fatalf("cancelled recite SSE terminal is not unique:\n%s", body)
	}
}

func apiAssertNativeSSE(t *testing.T, response *httptest.ResponseRecorder, want ...string) {
	t.Helper()
	if response.Code != http.StatusOK {
		t.Fatalf("status = %d, body = %s", response.Code, response.Body.String())
	}
	if contentType := response.Header().Get("Content-Type"); !strings.HasPrefix(contentType, "text/event-stream") {
		t.Fatalf("content type = %q", contentType)
	}
	body := response.Body.String()
	for _, event := range want {
		if !strings.Contains(body, "event: "+event) {
			t.Fatalf("missing %s event:\n%s", event, body)
		}
	}
}

func transcriptForHTTPTest() string {
	return "先天下之忧而忧"
}

func apiNewPhotoReciteTestRouter(
	t *testing.T,
	photos photo.Service,
	recites recite.Service,
	verifier AccessTokenVerifier,
) http.Handler {
	t.Helper()
	dependencies := apiTestDependencies(&fakeAuthService{}, &fakeSpaceService{}, verifier)
	dependencies.Photos = photos
	dependencies.Recite = recites
	return apiNewTestRouterWithDependencies(t, dependencies)
}

func apiPerformPhotoReciteRequest(
	t *testing.T,
	handler http.Handler,
	method, path, body, token, idempotencyKey, requestID string,
) *httptest.ResponseRecorder {
	t.Helper()
	request := httptest.NewRequest(method, path, bytes.NewBufferString(body))
	if body != "" {
		request.Header.Set("Content-Type", "application/json")
	}
	if token != "" {
		request.Header.Set("Authorization", "Bearer "+token)
	}
	if idempotencyKey != "" {
		request.Header.Set("Idempotency-Key", idempotencyKey)
	}
	if requestID != "" {
		request.Header.Set("X-Request-ID", requestID)
	}
	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, request)
	return recorder
}

var _ photo.Service = (*fakePhotoRouteService)(nil)
var _ photo.StreamingService = (*fakePhotoRouteService)(nil)
var _ recite.Service = (*fakeReciteRouteService)(nil)
var _ recite.StreamingService = (*fakeReciteRouteService)(nil)
