package httptransport

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/idempotency"
	"github.com/Kuaghara/complection/business-api/internal/recommendation"
	"github.com/Kuaghara/complection/business-api/internal/report"
	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/wrongbook"
)

type fakeWrongBookService struct {
	page        wrongbook.ListPage
	entry       wrongbook.Entry
	tags        []wrongbook.KnowledgeTag
	err         error
	lastActor   string
	lastAdd     wrongbook.AddManualInput
	lastOptions wrongbook.ListOptions
	corrected   bool
	lastSource  string
	lastCorrect string
}

func (f *fakeWrongBookService) List(
	_ context.Context,
	actor string,
	options wrongbook.ListOptions,
) (wrongbook.ListPage, error) {
	f.lastActor = actor
	f.lastOptions = options
	return f.page, f.err
}

func (f *fakeWrongBookService) Add(
	_ context.Context,
	_ string,
	_ wrongbook.AddInput,
) (wrongbook.Entry, error) {
	return f.entry, f.err
}

func (f *fakeWrongBookService) AddManual(
	_ context.Context,
	actor string,
	input wrongbook.AddManualInput,
) (wrongbook.Entry, error) {
	f.lastActor = actor
	f.lastAdd = input
	return f.entry, f.err
}

func (f *fakeWrongBookService) Update(
	_ context.Context,
	_ string,
	_ string,
	_ wrongbook.UpdateInput,
) (wrongbook.Entry, error) {
	return f.entry, f.err
}

func (f *fakeWrongBookService) Delete(context.Context, string, string) error { return f.err }

func (f *fakeWrongBookService) CorrectQuestionBySource(
	_ context.Context,
	actor string,
	sourceRecordID string,
	correctedText string,
) (bool, error) {
	f.lastActor = actor
	f.lastSource = sourceRecordID
	f.lastCorrect = correctedText
	return f.corrected, f.err
}

func (f *fakeWrongBookService) KnowledgeTags(
	context.Context,
	string,
) ([]wrongbook.KnowledgeTag, error) {
	return f.tags, f.err
}

type fakeRecommendationService struct {
	result       recommendation.GenerateResult
	items        []recommendation.Item
	err          error
	lastInput    recommendation.GenerateInput
	lastActor    string
	lastDeleteID string
}

func (f *fakeRecommendationService) Generate(
	_ context.Context,
	actor string,
	input recommendation.GenerateInput,
) (recommendation.GenerateResult, error) {
	f.lastActor = actor
	f.lastInput = input
	return f.result, f.err
}

func (f *fakeRecommendationService) List(
	context.Context,
	string,
) ([]recommendation.Item, error) {
	return f.items, f.err
}

func (f *fakeRecommendationService) Delete(
	_ context.Context,
	_ string,
	publicID string,
) error {
	f.lastDeleteID = publicID
	return f.err
}

type fakeReportService struct {
	weekly       report.WeeklyReport
	interpreted  report.Interpretation
	err          error
	interpretErr error
	lastAnchor   time.Time
}

func (f *fakeReportService) Weekly(
	context.Context,
	string,
) (report.WeeklyReport, error) {
	return f.weekly, f.err
}

func (f *fakeReportService) InterpretAt(
	_ context.Context,
	_ string,
	anchor time.Time,
) (report.Interpretation, error) {
	f.lastAnchor = anchor
	return f.interpreted, f.interpretErr
}

func TestWrongBookListUsesBearerAndPagination(t *testing.T) {
	wrongBook := &fakeWrongBookService{
		page: wrongbook.ListPage{
			Items: []wrongbook.Entry{{
				PublicID:     "wb_1",
				ItemID:       "item-1",
				KnowledgeTag: "矩阵",
				Source:       wrongbook.SourcePhoto,
				Priority:     3,
				ErrorCount:   2,
			}},
			Offset: 5,
			Limit:  10,
		},
	}
	handler := apiNewTestRouterWithDependencies(t, APIDependencies{
		Auth:      &fakeAuthService{},
		Spaces:    &fakeSpaceService{},
		Tickets:   &fakeWSTicketService{},
		Plans:     &fakePlanService{},
		WrongBook: wrongBook,
		Idempotency: &fakeIdempotencyService{
			claim: idempotency.ClaimResult{Acquired: true},
		},
		AccessTokenVerifier: &fakeAccessTokenVerifier{
			claims: security.AccessTokenClaims{UserPublicID: "usr_1"},
		},
	})

	recorder := apiPerformRequest(
		t,
		handler,
		http.MethodGet,
		"/api/wrongbook?offset=5&limit=10&knowledgeTag=%E7%9F%A9%E9%98%B5",
		"",
		"token",
		"request-1",
	)
	apiAssertCode(t, recorder, http.StatusOK, apiCodeOK)
	if wrongBook.lastActor != "usr_1" || wrongBook.lastOptions.Offset != 5 ||
		wrongBook.lastOptions.Limit != 10 || wrongBook.lastOptions.Tag != "矩阵" {
		t.Fatalf("unexpected list call: actor=%s options=%+v", wrongBook.lastActor, wrongBook.lastOptions)
	}
}

func TestWrongBookManualAddRequiresIdempotencyAndForwardsActor(t *testing.T) {
	wrongBook := &fakeWrongBookService{
		entry: wrongbook.Entry{
			PublicID:      "0012_0013",
			ItemID:        "manual_1",
			KnowledgeTag:  "线性代数",
			Source:        wrongbook.SourceManual,
			QuestionText:  "求矩阵 A 的特征值",
			WrongAnswer:   "答案 A",
			CorrectAnswer: "答案 B",
			Priority:      4,
			ErrorCount:    1,
		},
	}
	handler := apiNewTestRouterWithDependencies(t, APIDependencies{
		Auth:      &fakeAuthService{},
		Spaces:    &fakeSpaceService{},
		Tickets:   &fakeWSTicketService{},
		Plans:     &fakePlanService{},
		WrongBook: wrongBook,
		Idempotency: &fakeIdempotencyService{
			claim: idempotency.ClaimResult{Acquired: true},
		},
		AccessTokenVerifier: &fakeAccessTokenVerifier{
			claims: security.AccessTokenClaims{UserPublicID: "usr_1"},
		},
	})

	body := `{"questionText":"求矩阵 A 的特征值","wrongAnswer":"答案 A","correctAnswer":"答案 B","knowledgeTag":"线性代数","priority":4}`
	recorder := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/wrongbook",
		body,
		"token",
		"request-1",
	)
	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("missing Idempotency-Key status = %d, want 400", recorder.Code)
	}

	request := httptestNewRequest(http.MethodPost, "/api/wrongbook", body, "token", "request-1")
	request.Header.Set("Idempotency-Key", "wrongbook-manual-1")
	recorder = httptestServe(handler, request)
	apiAssertCode(t, recorder, http.StatusOK, apiCodeOK)
	if wrongBook.lastActor != "usr_1" || wrongBook.lastAdd.QuestionText != "求矩阵 A 的特征值" ||
		wrongBook.lastAdd.KnowledgeTag != "线性代数" || wrongBook.lastAdd.Priority != 4 {
		t.Fatalf("unexpected manual add call: actor=%s input=%+v", wrongBook.lastActor, wrongBook.lastAdd)
	}
	if !strings.Contains(recorder.Body.String(), `"publicId":"0012_0013"`) {
		t.Fatalf("response missing derived public ID: %s", recorder.Body.String())
	}
}

func TestWrongBookManualAddValidationError(t *testing.T) {
	wrongBook := &fakeWrongBookService{err: wrongbook.ErrInvalidInput}
	handler := apiNewTestRouterWithDependencies(t, APIDependencies{
		Auth:      &fakeAuthService{},
		Spaces:    &fakeSpaceService{},
		Tickets:   &fakeWSTicketService{},
		Plans:     &fakePlanService{},
		WrongBook: wrongBook,
		AccessTokenVerifier: &fakeAccessTokenVerifier{
			claims: security.AccessTokenClaims{UserPublicID: "usr_1"},
		},
	})
	request := httptestNewRequest(
		http.MethodPost,
		"/api/wrongbook",
		`{"questionText":""}`,
		"token",
		"request-1",
	)
	request.Header.Set("Idempotency-Key", "wrongbook-manual-invalid")
	recorder := httptestServe(handler, request)
	apiAssertCode(t, recorder, http.StatusBadRequest, apiCodeInvalid)
}

func TestWrongBookManualAddMapsPublicIDExhaustion(t *testing.T) {
	wrongBook := &fakeWrongBookService{err: wrongbook.ErrPublicIDRange}
	handler := apiNewTestRouterWithDependencies(t, APIDependencies{
		Auth:      &fakeAuthService{},
		Spaces:    &fakeSpaceService{},
		Tickets:   &fakeWSTicketService{},
		Plans:     &fakePlanService{},
		WrongBook: wrongBook,
		Idempotency: &fakeIdempotencyService{
			claim: idempotency.ClaimResult{Acquired: true},
		},
		AccessTokenVerifier: &fakeAccessTokenVerifier{
			claims: security.AccessTokenClaims{UserPublicID: "usr_1"},
		},
	})
	request := httptestNewRequest(
		http.MethodPost,
		"/api/wrongbook",
		`{"questionText":"题目"}`,
		"token",
		"request-1",
	)
	request.Header.Set("Idempotency-Key", "wrongbook-manual-exhausted")
	recorder := httptestServe(handler, request)
	apiAssertCode(t, recorder, http.StatusConflict, apiCodeWrongBookIDExhausted)
}

func TestRecommendationGenerateRequiresAndForwardsIdempotencyKey(t *testing.T) {
	recommendations := &fakeRecommendationService{
		result: recommendation.GenerateResult{
			GroupID: "group-1",
			Items: []recommendation.Item{{
				Question:      "求特征值",
				AnswerText:    "答案",
				KnowledgeTags: []string{"矩阵"},
				Reason:        "高频错误",
				Priority:      4,
				Source:        "AI",
			}},
		},
	}
	handler := apiNewTestRouterWithDependencies(t, APIDependencies{
		Auth:            &fakeAuthService{},
		Spaces:          &fakeSpaceService{},
		Tickets:         &fakeWSTicketService{},
		Plans:           &fakePlanService{},
		Recommendations: recommendations,
		AccessTokenVerifier: &fakeAccessTokenVerifier{
			claims: security.AccessTokenClaims{UserPublicID: "usr_1"},
		},
	})

	body := `{"knowledgeTags":["矩阵"],"count":1,"source":"AI"}`
	recorder := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/recommendations/generate",
		body,
		"token",
		"request-1",
	)
	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("missing Idempotency-Key status = %d, want 400", recorder.Code)
	}

	request := httptestNewRequest(
		http.MethodPost,
		"/api/recommendations/generate",
		body,
		"token",
		"request-1",
	)
	request.Header.Set("Idempotency-Key", "recommend-1")
	recorder = httptestServe(handler, request)
	apiAssertCode(t, recorder, http.StatusOK, apiCodeOK)
	if recommendations.lastInput.IdempotencyKey != "recommend-1" ||
		recommendations.lastInput.Source != "AI" {
		t.Fatalf("unexpected generate input: %+v", recommendations.lastInput)
	}
}

func TestWeeklyInterpretStreamUsesCursorlessSSE(t *testing.T) {
	reports := &fakeReportService{
		interpreted: report.Interpretation{
			Text:   "本周完成情况稳定。",
			Source: "SERVER_AI",
		},
	}
	handler := apiNewTestRouterWithDependencies(t, APIDependencies{
		Auth:    &fakeAuthService{},
		Spaces:  &fakeSpaceService{},
		Tickets: &fakeWSTicketService{},
		Plans:   &fakePlanService{},
		Reports: reports,
		AccessTokenVerifier: &fakeAccessTokenVerifier{
			claims: security.AccessTokenClaims{UserPublicID: "usr_1"},
		},
	})
	recorder := apiPerformRequest(
		t,
		handler,
		http.MethodPost,
		"/api/reports/weekly/interpret/stream",
		`{"weekStart":"2026-11-16"}`,
		"token",
		"request-1",
	)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d; body=%s", recorder.Code, recorder.Body.String())
	}
	body := recorder.Body.String()
	for _, event := range []string{"event: start", "event: stage", "event: delta", "event: final", "event: done"} {
		if !strings.Contains(body, event) {
			t.Fatalf("missing %q in SSE body: %s", event, body)
		}
	}
	if got := reports.lastAnchor.Format("2006-01-02"); got != "2026-11-16" {
		t.Fatalf("anchor = %s", got)
	}
}

func httptestNewRequest(
	method string,
	path string,
	body string,
	token string,
	requestID string,
) *http.Request {
	request, err := http.NewRequest(method, path, strings.NewReader(body))
	if err != nil {
		panic(err)
	}
	request.Header.Set("Content-Type", "application/json")
	request.Header.Set("Authorization", "Bearer "+token)
	if requestID != "" {
		request.Header.Set("X-Request-Id", requestID)
	}
	return request
}

func httptestServe(handler http.Handler, request *http.Request) *httptest.ResponseRecorder {
	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, request)
	return recorder
}

var (
	_ WrongBookService      = (*fakeWrongBookService)(nil)
	_ RecommendationService = (*fakeRecommendationService)(nil)
	_ ReportService         = (*fakeReportService)(nil)
)
