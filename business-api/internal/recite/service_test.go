package recite_test

import (
	"context"
	"errors"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/recite"
	"github.com/Kuaghara/complection/business-api/internal/recite/recitefake"
)

const (
	actorID   = "usr_actor"
	spaceID   = "spc_active"
	articleID = "AAAAAAAAAAAAAAAAAAAAAAAAAA"
	otherID   = "ZZZZZZZZZZZZZZZZZZZZZZZZZZ"
)

type harness struct {
	service     recite.Service
	repository  *recitefake.Repository
	transcriber *recitefake.Transcriber
	reviewer    *recitefake.Reviewer
	now         time.Time
}

func newHarness(t *testing.T, targetText string) *harness {
	t.Helper()
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	repository := recitefake.NewRepository(spaceID)
	repository.PutArticle(recite.Article{
		PublicID:   articleID,
		UserID:     actorID,
		SpaceID:    spaceID,
		Title:      "岳阳楼记",
		Content:    targetText,
		SourceType: recite.SourceManual,
		CreatedAt:  now,
		UpdatedAt:  now,
	})
	transcriber := &recitefake.Transcriber{}
	reviewer := &recitefake.Reviewer{Result: recite.ReviewResult{Suggestion: "注意语气停顿。"}}
	next := byte('B')
	service, err := recite.NewService(
		repository,
		recite.WithClock(func() time.Time { return now }),
		recite.WithTranscriber(transcriber),
		recite.WithReviewer(reviewer),
		recite.WithIDGenerator(func() (string, error) {
			if next > 'Z' {
				t.Fatal("test ID generator exhausted")
			}
			value := strings.Repeat(string(next), 26)
			next++
			return value, nil
		}),
	)
	if err != nil {
		t.Fatalf("NewService() error = %v", err)
	}
	return &harness{
		service:     service,
		repository:  repository,
		transcriber: transcriber,
		reviewer:    reviewer,
		now:         now,
	}
}

func twentyCharacterTarget() string {
	return "甲乙丙丁戊己庚辛壬癸子丑寅卯辰巳午未申酉"
}

func transcriptMissing(t *testing.T, count int) string {
	t.Helper()
	runes := []rune(twentyCharacterTarget())
	if count < 0 || count >= len(runes) {
		t.Fatalf("invalid missing count %d", count)
	}
	return string(runes[:len(runes)-count])
}

func TestArticleCRUDScopesByUserAndSpace(t *testing.T) {
	repository := recitefake.NewRepository(spaceID)
	next := byte('A')
	service, err := recite.NewService(
		repository,
		recite.WithIDGenerator(func() (string, error) {
			value := strings.Repeat(string(next), 26)
			next++
			return value, nil
		}),
	)
	if err != nil {
		t.Fatal(err)
	}

	created, err := service.CreateArticle(context.Background(), actorID, recite.CreateArticleInput{
		Title:   "  论语  ",
		Content: "  学而时习之  ",
	})
	if err != nil {
		t.Fatalf("CreateArticle() error = %v", err)
	}
	if created.Title != "论语" || created.Content != "学而时习之" || created.UserID != actorID || created.SpaceID != spaceID {
		t.Fatalf("created = %#v", created)
	}

	updatedTitle := "论语·学而"
	updated, err := service.UpdateArticle(context.Background(), actorID, created.PublicID, recite.UpdateArticleInput{
		Title: &updatedTitle,
	})
	if err != nil {
		t.Fatalf("UpdateArticle() error = %v", err)
	}
	if updated.Title != updatedTitle || updated.Content != "学而时习之" {
		t.Fatalf("updated = %#v", updated)
	}

	page, err := service.ListArticles(context.Background(), actorID, recite.ArticleListOptions{})
	if err != nil {
		t.Fatalf("ListArticles() error = %v", err)
	}
	if len(page.Items) != 1 || page.Items[0].PublicID != created.PublicID {
		t.Fatalf("page = %#v", page)
	}

	if _, err := service.UpdateArticle(context.Background(), "usr_other", created.PublicID, recite.UpdateArticleInput{Title: &updatedTitle}); !errors.Is(err, recite.ErrArticleNotFound) {
		t.Fatalf("cross-user update error = %v, want ErrArticleNotFound", err)
	}

	if err := service.DeleteArticle(context.Background(), actorID, created.PublicID); err != nil {
		t.Fatalf("DeleteArticle() error = %v", err)
	}
	page, err = service.ListArticles(context.Background(), actorID, recite.ArticleListOptions{})
	if err != nil || len(page.Items) != 0 {
		t.Fatalf("deleted page = %#v, error = %v", page, err)
	}
}

func TestBuiltinArticleIsReadOnly(t *testing.T) {
	h := newHarness(t, "学而时习之")
	article := h.repository.Articles[articleID]
	article.IsBuiltin = true
	h.repository.PutArticle(article)

	title := "修改"
	if _, err := h.service.UpdateArticle(context.Background(), actorID, articleID, recite.UpdateArticleInput{Title: &title}); !errors.Is(err, recite.ErrArticleReadOnly) {
		t.Fatalf("UpdateArticle() error = %v, want ErrArticleReadOnly", err)
	}
	if err := h.service.DeleteArticle(context.Background(), actorID, articleID); !errors.Is(err, recite.ErrArticleReadOnly) {
		t.Fatalf("DeleteArticle() error = %v, want ErrArticleReadOnly", err)
	}
}

func TestMaterialSourceValidation(t *testing.T) {
	repository := recitefake.NewRepository(spaceID)
	service, err := recite.NewService(repository)
	if err != nil {
		t.Fatal(err)
	}
	_, err = service.CreateArticle(context.Background(), actorID, recite.CreateArticleInput{
		Title:      "资料摘录",
		Content:    "正文",
		SourceType: recite.SourceMaterial,
	})
	if !errors.Is(err, recite.ErrInvalidSource) {
		t.Fatalf("error = %v, want ErrInvalidSource", err)
	}
}

func TestReviewOnlyRunsInsideAccuracyWindow(t *testing.T) {
	tests := []struct {
		name         string
		missing      int
		wantAccuracy float64
		wantReview   bool
		wantLow      bool
	}{
		{name: "100", missing: 0, wantAccuracy: 100, wantReview: false, wantLow: false},
		{name: "95 exclusive upper boundary", missing: 1, wantAccuracy: 95, wantReview: false, wantLow: false},
		{name: "90", missing: 2, wantAccuracy: 90, wantReview: true, wantLow: false},
		{name: "85 inclusive lower boundary", missing: 3, wantAccuracy: 85, wantReview: true, wantLow: true},
		{name: "80", missing: 4, wantAccuracy: 80, wantReview: false, wantLow: true},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			h := newHarness(t, twentyCharacterTarget())
			h.transcriber.Result = recite.ASRResult{
				Text:       transcriptMissing(t, test.missing),
				Confidence: 0.96,
			}
			session, err := h.service.StartCheck(context.Background(), actorID, articleID)
			if err != nil {
				t.Fatalf("StartCheck() error = %v", err)
			}
			result, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID)
			if err != nil {
				t.Fatalf("FinishCheck() error = %v", err)
			}
			if result.Accuracy != test.wantAccuracy {
				t.Fatalf("accuracy = %v, want %v", result.Accuracy, test.wantAccuracy)
			}
			if result.LowAccuracy != test.wantLow {
				t.Fatalf("lowAccuracy = %v, want %v", result.LowAccuracy, test.wantLow)
			}
			if gotReview := len(h.reviewer.Requests) == 1; gotReview != test.wantReview {
				t.Fatalf("review calls = %d, want review=%v", len(h.reviewer.Requests), test.wantReview)
			}
			if test.wantReview {
				if result.SuggestionSource != recite.SuggestionHybrid {
					t.Fatalf("suggestion source = %s, want HYBRID", result.SuggestionSource)
				}
				if h.reviewer.Requests[0].DeterministicScore != test.wantAccuracy {
					t.Fatalf("review score = %v, want %v", h.reviewer.Requests[0].DeterministicScore, test.wantAccuracy)
				}
			} else if result.SuggestionSource != recite.SuggestionRule {
				t.Fatalf("suggestion source = %s, want RULE", result.SuggestionSource)
			}
		})
	}
}

func TestFinishCheckStreamEmitsReviewProgressAndDelta(t *testing.T) {
	h := newHarness(t, twentyCharacterTarget())
	h.transcriber.Result = recite.ASRResult{
		Text:       transcriptMissing(t, 2),
		Confidence: 0.93,
	}
	session, err := h.service.StartCheck(context.Background(), actorID, articleID)
	if err != nil {
		t.Fatal(err)
	}
	streaming, ok := h.service.(recite.StreamingService)
	if !ok {
		t.Fatal("recite service does not implement StreamingService")
	}
	var events []recite.StreamEvent
	result, err := streaming.FinishCheckStream(
		context.Background(),
		actorID,
		session.SessionID,
		func(event recite.StreamEvent) error {
			events = append(events, event)
			return nil
		},
	)
	if err != nil {
		t.Fatalf("FinishCheckStream() error = %v", err)
	}
	if result.Accuracy != 90 {
		t.Fatalf("result = %#v", result)
	}
	if len(events) < 4 {
		t.Fatalf("events = %#v", events)
	}
	foundDelta := false
	for _, event := range events {
		if event.Event == "delta" && event.Field == "suggestion" && event.Delta != "" {
			foundDelta = true
		}
	}
	if !foundDelta {
		t.Fatalf("events do not contain a review delta: %#v", events)
	}
}

func TestAIUnavailableFallsBackToRules(t *testing.T) {
	h := newHarness(t, twentyCharacterTarget())
	h.transcriber.Result = recite.ASRResult{Text: transcriptMissing(t, 2), Confidence: 0.9}
	h.reviewer.Err = context.DeadlineExceeded

	session, err := h.service.StartCheck(context.Background(), actorID, articleID)
	if err != nil {
		t.Fatal(err)
	}
	result, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID)
	if err != nil {
		t.Fatalf("FinishCheck() error = %v", err)
	}
	if result.Accuracy != 90 || result.SuggestionSource != recite.SuggestionRule || result.Suggestion == "" {
		t.Fatalf("result = %#v", result)
	}
}

func TestAIReviewCannotOverrideDeterministicComparison(t *testing.T) {
	h := newHarness(t, twentyCharacterTarget())
	h.transcriber.Result = recite.ASRResult{Text: transcriptMissing(t, 2), Confidence: 0.91}
	h.reviewer.Result = recite.ReviewResult{
		Suggestion:         "AI 建议。",
		MissingWords:       []string{"AI 伪造漏词"},
		WrongWords:         []string{"AI 伪造错词"},
		LowConfidenceWords: []string{"AI 伪造低置信"},
	}
	session, err := h.service.StartCheck(context.Background(), actorID, articleID)
	if err != nil {
		t.Fatal(err)
	}
	result, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID)
	if err != nil {
		t.Fatal(err)
	}
	if result.Accuracy != 90 || len(result.MissingWords) != 1 || result.MissingWords[0] != "申酉" {
		t.Fatalf("result = %#v", result)
	}
	for _, value := range append(append([]string{}, result.MissingWords...), result.WrongWords...) {
		if strings.Contains(value, "AI") {
			t.Fatalf("AI overrode deterministic comparison: %#v", result)
		}
	}
}

func TestASRErrorKeepsSessionRetryable(t *testing.T) {
	h := newHarness(t, twentyCharacterTarget())
	h.transcriber.FinalizeErr = errors.New("ASR unavailable")
	session, err := h.service.StartCheck(context.Background(), actorID, articleID)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID); !errors.Is(err, recite.ErrASRUnavailable) {
		t.Fatalf("first FinishCheck() error = %v, want ErrASRUnavailable", err)
	}

	h.transcriber.FinalizeErr = nil
	h.transcriber.Result = recite.ASRResult{Text: twentyCharacterTarget(), Confidence: 1}
	result, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID)
	if err != nil || result.Accuracy != 100 {
		t.Fatalf("retry result = %#v, error = %v", result, err)
	}
}

func TestFinishIsIdempotentAndCrossUserIsHidden(t *testing.T) {
	h := newHarness(t, twentyCharacterTarget())
	h.transcriber.Result = recite.ASRResult{Text: twentyCharacterTarget(), Confidence: 0.99}
	session, err := h.service.StartCheck(context.Background(), actorID, articleID)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := h.service.FinishCheck(context.Background(), "usr_other", session.SessionID); !errors.Is(err, recite.ErrSessionNotFound) {
		t.Fatalf("cross-user FinishCheck() error = %v, want ErrSessionNotFound", err)
	}
	first, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID)
	if err != nil {
		t.Fatal(err)
	}
	second, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID)
	if err != nil {
		t.Fatal(err)
	}
	if first.Accuracy != second.Accuracy || h.transcriber.Finalized != 1 {
		t.Fatalf("first = %#v, second = %#v, ASR calls = %d", first, second, h.transcriber.Finalized)
	}
}

func TestConfirmCheckIsIdempotentAndPreservesRawAccuracy(t *testing.T) {
	h := newHarness(t, twentyCharacterTarget())
	h.transcriber.Result = recite.ASRResult{Text: transcriptMissing(t, 2), Confidence: 0.93}
	session, err := h.service.StartCheck(context.Background(), actorID, articleID)
	if err != nil {
		t.Fatal(err)
	}
	result, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID)
	if err != nil {
		t.Fatal(err)
	}
	if result.Accuracy != 90 || result.SuggestionSource != recite.SuggestionHybrid {
		t.Fatalf("result = %#v", result)
	}

	first, err := h.service.ConfirmCheck(context.Background(), actorID, session.SessionID, "confirm-1")
	if err != nil {
		t.Fatalf("first ConfirmCheck() error = %v", err)
	}
	second, err := h.service.ConfirmCheck(context.Background(), actorID, session.SessionID, "confirm-1")
	if err != nil {
		t.Fatalf("second ConfirmCheck() error = %v", err)
	}
	if first.PublicID != second.PublicID || first.Accuracy != 90 || h.repository.CreateRecordAttempts != 1 {
		t.Fatalf("first = %#v, second = %#v, attempts = %d", first, second, h.repository.CreateRecordAttempts)
	}
	if _, err := h.service.ConfirmCheck(context.Background(), actorID, session.SessionID, "confirm-2"); !errors.Is(err, recite.ErrIdempotencyConflict) {
		t.Fatalf("different key error = %v, want ErrIdempotencyConflict", err)
	}
}

func TestCheckSessionPersistsAcrossServiceRecreation(t *testing.T) {
	h := newHarness(t, twentyCharacterTarget())
	session, err := h.service.StartCheck(context.Background(), actorID, articleID)
	if err != nil {
		t.Fatal(err)
	}
	transcript := recite.ASRResult{
		Text:       transcriptMissing(t, 1),
		Confidence: 0.97,
	}
	if err := h.service.SubmitTranscript(
		context.Background(),
		actorID,
		session.SessionID,
		transcript,
	); err != nil {
		t.Fatalf("SubmitTranscript() error = %v", err)
	}

	restarted, err := recite.NewService(
		h.repository,
		recite.WithClock(func() time.Time { return h.now }),
		recite.WithReviewer(h.reviewer),
	)
	if err != nil {
		t.Fatal(err)
	}
	result, err := restarted.FinishCheck(context.Background(), actorID, session.SessionID)
	if err != nil {
		t.Fatalf("FinishCheck() after recreation error = %v", err)
	}
	if result.Accuracy != 95 || result.ASRText != transcript.Text {
		t.Fatalf("result after recreation = %#v", result)
	}
	if h.transcriber.Finalized != 0 {
		t.Fatalf("persisted transcript unexpectedly called ASR finalizer %d times", h.transcriber.Finalized)
	}

	record, err := restarted.ConfirmCheck(
		context.Background(),
		actorID,
		session.SessionID,
		"persisted-confirm",
	)
	if err != nil {
		t.Fatalf("ConfirmCheck() after recreation error = %v", err)
	}
	if record.SessionID != session.SessionID || record.Accuracy != 95 {
		t.Fatalf("record after recreation = %#v", record)
	}
}

func TestConcurrentConfirmReturnsOneDurableRecord(t *testing.T) {
	h := newHarness(t, twentyCharacterTarget())
	h.transcriber.Result = recite.ASRResult{
		Text:       twentyCharacterTarget(),
		Confidence: 1,
	}
	session, err := h.service.StartCheck(context.Background(), actorID, articleID)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID); err != nil {
		t.Fatal(err)
	}
	service, err := recite.NewService(
		h.repository,
		recite.WithClock(func() time.Time { return h.now }),
		recite.WithReviewer(h.reviewer),
	)
	if err != nil {
		t.Fatal(err)
	}

	const callers = 16
	records := make([]recite.Record, callers)
	errs := make([]error, callers)
	var wait sync.WaitGroup
	wait.Add(callers)
	for index := 0; index < callers; index++ {
		index := index
		go func() {
			defer wait.Done()
			records[index], errs[index] = service.ConfirmCheck(
				context.Background(),
				actorID,
				session.SessionID,
				"same-confirm-key",
			)
		}()
	}
	wait.Wait()

	for index, confirmErr := range errs {
		if confirmErr != nil {
			t.Fatalf("caller %d error = %v", index, confirmErr)
		}
		if records[index].PublicID != records[0].PublicID {
			t.Fatalf("caller %d public id = %s, want %s", index, records[index].PublicID, records[0].PublicID)
		}
	}
	if h.repository.RecordCount() != 1 || h.repository.CreateRecordAttempts != 1 {
		t.Fatalf(
			"records = %d, create attempts = %d, want one each",
			h.repository.RecordCount(),
			h.repository.CreateRecordAttempts,
		)
	}
}

func TestCancelAndExpiry(t *testing.T) {
	t.Run("cancel", func(t *testing.T) {
		h := newHarness(t, twentyCharacterTarget())
		session, err := h.service.StartCheck(context.Background(), actorID, articleID)
		if err != nil {
			t.Fatal(err)
		}
		if err := h.service.CancelCheck(context.Background(), actorID, session.SessionID); err != nil {
			t.Fatalf("CancelCheck() error = %v", err)
		}
		if _, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID); !errors.Is(err, recite.ErrCheckCancelled) {
			t.Fatalf("FinishCheck() error = %v, want ErrCheckCancelled", err)
		}
		if h.transcriber.Cancelled != 1 {
			t.Fatalf("ASR cancel calls = %d, want 1", h.transcriber.Cancelled)
		}
	})

	t.Run("expiry", func(t *testing.T) {
		h := newHarness(t, twentyCharacterTarget())
		now := h.now
		repository := h.repository
		transcriber := h.transcriber
		reviewer := h.reviewer
		svc, err := recite.NewService(
			repository,
			recite.WithClock(func() time.Time { return now }),
			recite.WithSessionTTL(time.Minute),
			recite.WithTranscriber(transcriber),
			recite.WithReviewer(reviewer),
			recite.WithIDGenerator(func() (string, error) { return strings.Repeat("Q", 26), nil }),
		)
		if err != nil {
			t.Fatal(err)
		}
		session, err := svc.StartCheck(context.Background(), actorID, articleID)
		if err != nil {
			t.Fatal(err)
		}
		now = now.Add(2 * time.Minute)
		if _, err := svc.FinishCheck(context.Background(), actorID, session.SessionID); !errors.Is(err, recite.ErrSessionExpired) {
			t.Fatalf("FinishCheck() error = %v, want ErrSessionExpired", err)
		}
	})
}

func TestInvalidIdempotencyKeyIsRejected(t *testing.T) {
	h := newHarness(t, twentyCharacterTarget())
	h.transcriber.Result = recite.ASRResult{Text: twentyCharacterTarget(), Confidence: 1}
	session, err := h.service.StartCheck(context.Background(), actorID, articleID)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := h.service.FinishCheck(context.Background(), actorID, session.SessionID); err != nil {
		t.Fatal(err)
	}
	if _, err := h.service.ConfirmCheck(context.Background(), actorID, session.SessionID, " "); !errors.Is(err, recite.ErrInvalidIdempotencyKey) {
		t.Fatalf("ConfirmCheck() error = %v, want ErrInvalidIdempotencyKey", err)
	}
}
