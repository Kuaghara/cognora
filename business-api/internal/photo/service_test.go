package photo_test

import (
	"context"
	"errors"
	"fmt"
	. "github.com/Kuaghara/complection/business-api/internal/photo"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/photo/photofake"
)

func TestSolveCreatesSolveRecordAndJudgeSession(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))

	result, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("Solve() error = %v", err)
	}
	if result.Mode != ModeSolve || result.ResultSource != ResultSourceServerAI {
		t.Fatalf("result = %#v", result)
	}
	if result.ProblemRecordID != "00000000000000000000000001" ||
		result.JudgeSessionID != "00000000000000000000000002" {
		t.Fatalf("ids = %q, %q", result.ProblemRecordID, result.JudgeSessionID)
	}
	if !result.ExpiresAt.Equal(now.Add(DefaultJudgeSessionTTL)) {
		t.Fatalf("expiresAt = %v", result.ExpiresAt)
	}
	problem, ok := repository.Problem("usr_actor", "00000000000000000000000004", result.ProblemRecordID)
	if !ok {
		t.Fatal("problem record missing")
	}
	if problem.Mode != ModeSolve || problem.IsCorrect != nil || problem.Score != nil ||
		problem.AnswerText != "" || problem.QuestionText != "求 1+1" ||
		len(problem.KnowledgeTags) != 1 || problem.KnowledgeTags[0] != "加法" {
		t.Fatalf("problem = %#v", problem)
	}
	session, ok := repository.Session("usr_actor", "00000000000000000000000004", result.JudgeSessionID)
	if !ok {
		t.Fatal("judge session missing")
	}
	if session.Status != SessionSolved || !session.ExpiresAt.Equal(result.ExpiresAt) ||
		session.ProblemRecordID != result.ProblemRecordID {
		t.Fatalf("session = %#v", session)
	}
	if processor.SolveCalls() != 1 {
		t.Fatalf("solve calls = %d", processor.SolveCalls())
	}
	idempotency, ok := repository.Idempotency("usr_actor", "idem-solve")
	if !ok || len(idempotency.ResponseSnapshot) == 0 {
		t.Fatalf("idempotency = %#v, ok=%v", idempotency, ok)
	}
}

func TestSolveStreamEmitsNativeFeatureEvents(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	streaming, ok := service.(StreamingService)
	if !ok {
		t.Fatal("photo service does not implement StreamingService")
	}

	var events []StreamEvent
	result, err := streaming.SolveStream(
		context.Background(),
		validSolveInput(),
		func(event StreamEvent) error {
			events = append(events, event)
			return nil
		},
	)
	if err != nil {
		t.Fatalf("SolveStream() error = %v", err)
	}
	if result.Solution.Answer != "2" {
		t.Fatalf("result = %#v", result)
	}
	if len(events) != 2 ||
		events[0].Stage != "ocr" ||
		events[1].Event != "delta" ||
		events[1].Delta != "1+1=2" {
		t.Fatalf("events = %#v", events)
	}
}

func TestSolveReplaySameKeyDoesNotCallAITwice(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))

	first, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("first Solve() error = %v", err)
	}
	idempotency, ok := repository.Idempotency("usr_actor", "idem-solve")
	if !ok {
		t.Fatal("solve idempotency snapshot missing")
	}
	rawSnapshot := string(idempotency.ResponseSnapshot)
	lowerSnapshot := strings.ToLower(rawSnapshot)
	if strings.Contains(lowerSnapshot, "solution") || strings.Contains(lowerSnapshot, "analysis") || strings.Contains(lowerSnapshot, "1+1=2") {
		t.Fatalf("temporary reference leaked into idempotency snapshot: %s", rawSnapshot)
	}

	second, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("second Solve() error = %v", err)
	}
	if first.ProblemRecordID != second.ProblemRecordID || first.JudgeSessionID != second.JudgeSessionID ||
		first.Solution.Answer != second.Solution.Answer ||
		first.Solution.Analysis != second.Solution.Analysis {
		t.Fatalf("replay mismatch: first=%#v second=%#v", first, second)
	}
	if processor.SolveCalls() != 1 || processor.ReferenceCalls() != 1 || repository.ProblemCount() != 1 {
		t.Fatalf(
			"solveCalls=%d referenceCalls=%d problems=%d",
			processor.SolveCalls(),
			processor.ReferenceCalls(),
			repository.ProblemCount(),
		)
	}
	if _, err := service.Judge(context.Background(), validJudgeInput(second.JudgeSessionID)); err != nil {
		t.Fatalf("Judge() after replay error = %v", err)
	}
}

func TestRuleSolveReplayRecomputesWithoutAReferenceRead(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{
		solveFn: func(context.Context, SolveAIRequest) (SolveAIResult, error) {
			return SolveAIResult{}, errors.New("ai unavailable")
		},
	}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	input := validSolveInput()
	input.ClientOCRText = "求 987000+654"

	first, err := service.Solve(context.Background(), input)
	if err != nil {
		t.Fatalf("first Solve() error = %v", err)
	}
	idempotency, ok := repository.Idempotency("usr_actor", "idem-solve")
	if !ok {
		t.Fatal("solve idempotency snapshot missing")
	}
	rawSnapshot := string(idempotency.ResponseSnapshot)
	lowerSnapshot := strings.ToLower(rawSnapshot)
	if strings.Contains(lowerSnapshot, "solution") || strings.Contains(lowerSnapshot, "analysis") || strings.Contains(lowerSnapshot, "987654") {
		t.Fatalf("temporary RULE answer leaked into idempotency snapshot: %s", rawSnapshot)
	}

	second, err := service.Solve(context.Background(), input)
	if err != nil {
		t.Fatalf("second Solve() error = %v", err)
	}
	if second.ResultSource != ResultSourceRule || second.Solution.Answer != "987654" {
		t.Fatalf("unexpected replay result: %+v", second)
	}
	if first.JudgeSessionID != second.JudgeSessionID || processor.ReferenceCalls() != 0 {
		t.Fatalf("judge session mismatch or unexpected reference read: %+v calls=%d", second, processor.ReferenceCalls())
	}
}

func TestSolveReplayReferenceExpiredReturnsRecoverableError(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))

	if _, err := service.Solve(context.Background(), validSolveInput()); err != nil {
		t.Fatalf("first Solve() error = %v", err)
	}
	now = now.Add(DefaultJudgeSessionTTL)
	if _, err := service.Solve(context.Background(), validSolveInput()); !errors.Is(err, ErrReferenceExpired) {
		t.Fatalf("replay error = %v, want ErrReferenceExpired", err)
	}
	if processor.SolveCalls() != 1 || processor.ReferenceCalls() != 0 {
		t.Fatalf("unexpected calls: solve=%d reference=%d", processor.SolveCalls(), processor.ReferenceCalls())
	}
}

func TestArchivedSolveReplayReturnsRecoverableExpiredReference(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	input := validSolveInput()
	if _, err := service.Solve(context.Background(), input); err != nil {
		t.Fatalf("first Solve() error = %v", err)
	}
	record, ok := repository.Idempotency("usr_actor", "idem-solve")
	if !ok || len(record.ResponseSnapshot) == 0 {
		t.Fatal("idempotency snapshot missing")
	}
	archived := append([]byte(`{"version":3,"mode":"SOLVE","problemRecordId":"`), record.ResponseSnapshot...)
	_ = archived
	expired := now.Add(-time.Hour)
	updated := []byte(fmt.Sprintf(
		`{"version":3,"mode":"SOLVE","problemRecordId":"00000000000000000000000001","judgeSessionId":"00000000000000000000000002","questionText":"求 1+1","expiresAt":"%s","resultSource":"SERVER_AI","recovery":"ARCHIVE"}`,
		expired.Format(time.RFC3339Nano),
	))
	repository.SetIdempotencySnapshot("usr_actor", "idem-solve", updated)
	if _, err := service.Solve(context.Background(), input); !errors.Is(err, ErrReferenceExpired) {
		t.Fatalf("replay error = %v, want ErrReferenceExpired", err)
	}
	if processor.ReferenceCalls() != 0 {
		t.Fatalf("archived replay unexpectedly read ai-redis: %d", processor.ReferenceCalls())
	}
}
func TestSolveReplayMissingAIReferenceReturnsRecoverableError(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))

	if _, err := service.Solve(context.Background(), validSolveInput()); err != nil {
		t.Fatalf("first Solve() error = %v", err)
	}
	processor.referenceFn = func(context.Context, ReferenceRequest) (ReferenceResult, error) {
		return ReferenceResult{}, errors.Join(ErrReferenceExpired, errors.New("missing in ai-redis"))
	}
	if _, err := service.Solve(context.Background(), validSolveInput()); !errors.Is(err, ErrReferenceExpired) {
		t.Fatalf("replay error = %v, want ErrReferenceExpired", err)
	}
}

func TestSolveSameKeyDifferentRequestReturnsConflict(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))

	if _, err := service.Solve(context.Background(), validSolveInput()); err != nil {
		t.Fatalf("Solve() error = %v", err)
	}
	changed := validSolveInput()
	changed.ClientOCRText = "求 2+2"
	if _, err := service.Solve(context.Background(), changed); !errors.Is(err, ErrIdempotencyConflict) {
		t.Fatalf("error = %v, want ErrIdempotencyConflict", err)
	}
	if processor.SolveCalls() != 1 || repository.ProblemCount() != 1 {
		t.Fatalf("calls=%d problems=%d", processor.SolveCalls(), repository.ProblemCount())
	}
}

func TestJudgeUpdatesSameProblemRecordAndCompletesSession(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	solved, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("Solve() error = %v", err)
	}

	result, err := service.Judge(context.Background(), validJudgeInput(solved.JudgeSessionID))
	if err != nil {
		t.Fatalf("Judge() error = %v", err)
	}
	if result.Mode != ModeJudge || !result.IsCorrect || result.Score != 100 ||
		result.ProblemRecordID != solved.ProblemRecordID || result.JudgeSessionID != solved.JudgeSessionID {
		t.Fatalf("result = %#v", result)
	}
	if repository.ProblemCount() != 1 {
		t.Fatalf("problem count = %d", repository.ProblemCount())
	}
	problem, _ := repository.Problem("usr_actor", "00000000000000000000000004", solved.ProblemRecordID)
	if problem.Mode != ModeJudge || problem.IsCorrect == nil || !*problem.IsCorrect ||
		problem.Score == nil || *problem.Score != 100 || problem.AnswerText != "" {
		t.Fatalf("problem = %#v", problem)
	}
	session, _ := repository.Session("usr_actor", "00000000000000000000000004", solved.JudgeSessionID)
	if session.Status != SessionCompleted {
		t.Fatalf("session status = %s", session.Status)
	}
	if processor.JudgeCalls() != 1 {
		t.Fatalf("judge calls = %d", processor.JudgeCalls())
	}
}

func TestJudgeReplaySameKeyReturnsFirstResult(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	solved, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("Solve() error = %v", err)
	}
	first, err := service.Judge(context.Background(), validJudgeInput(solved.JudgeSessionID))
	if err != nil {
		t.Fatalf("first Judge() error = %v", err)
	}
	second, err := service.Judge(context.Background(), validJudgeInput(solved.JudgeSessionID))
	if err != nil {
		t.Fatalf("second Judge() error = %v", err)
	}
	if first.Score != second.Score || first.Explanation != second.Explanation || first.ProblemRecordID != second.ProblemRecordID {
		t.Fatalf("replay mismatch: first=%#v second=%#v", first, second)
	}
	if processor.JudgeCalls() != 1 {
		t.Fatalf("judge calls = %d", processor.JudgeCalls())
	}
}

func TestJudgeNewKeyAfterCompletionIsUnavailable(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	solved, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("Solve() error = %v", err)
	}
	if _, err := service.Judge(context.Background(), validJudgeInput(solved.JudgeSessionID)); err != nil {
		t.Fatalf("Judge() error = %v", err)
	}
	other := validJudgeInput(solved.JudgeSessionID)
	other.IdempotencyKey = "idem-judge-2"
	other.RequestID = "req-judge-2"
	if _, err := service.Judge(context.Background(), other); !errors.Is(err, ErrJudgeSessionUnavailable) {
		t.Fatalf("error = %v, want ErrJudgeSessionUnavailable", err)
	}
	if processor.JudgeCalls() != 1 {
		t.Fatalf("judge calls = %d", processor.JudgeCalls())
	}
	if _, ok := repository.Idempotency("usr_actor", "idem-judge-2"); ok {
		t.Fatal("failed second reservation was not released")
	}
}

func TestConcurrentJudgeSubmissionsAllowOnlyOneOwner(t *testing.T) {
	repository := newTestRepository()
	started := make(chan struct{})
	release := make(chan struct{})
	processor := &fakeProcessor{
		judgeFn: func(context.Context, JudgeAIRequest) (JudgeAIResult, error) {
			close(started)
			<-release
			return defaultJudgeResult(), nil
		},
	}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	solved, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("Solve() error = %v", err)
	}

	firstDone := make(chan error, 1)
	go func() {
		_, judgeErr := service.Judge(context.Background(), validJudgeInput(solved.JudgeSessionID))
		firstDone <- judgeErr
	}()
	select {
	case <-started:
	case <-time.After(2 * time.Second):
		t.Fatal("first judge did not reach processor")
	}
	second := validJudgeInput(solved.JudgeSessionID)
	second.IdempotencyKey = "idem-judge-2"
	second.RequestID = "req-judge-2"
	if _, err := service.Judge(context.Background(), second); !errors.Is(err, ErrJudgeSessionBusy) {
		t.Fatalf("second error = %v, want ErrJudgeSessionBusy", err)
	}
	close(release)
	if err := <-firstDone; err != nil {
		t.Fatalf("first Judge() error = %v", err)
	}
	problem, _ := repository.Problem("usr_actor", "00000000000000000000000004", solved.ProblemRecordID)
	if problem.Mode != ModeJudge || repository.ProblemCount() != 1 {
		t.Fatalf("problem count=%d problem=%#v", repository.ProblemCount(), problem)
	}
}

func TestJudgeExpiredSessionMarksExpiredAndPreservesSolve(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	solved, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("Solve() error = %v", err)
	}
	now = now.Add(DefaultJudgeSessionTTL)

	if _, err := service.Judge(context.Background(), validJudgeInput(solved.JudgeSessionID)); !errors.Is(err, ErrJudgeSessionExpired) {
		t.Fatalf("error = %v, want ErrJudgeSessionExpired", err)
	}
	problem, _ := repository.Problem("usr_actor", "00000000000000000000000004", solved.ProblemRecordID)
	if problem.Mode != ModeSolve || problem.IsCorrect != nil {
		t.Fatalf("problem = %#v", problem)
	}
	session, _ := repository.Session("usr_actor", "00000000000000000000000004", solved.JudgeSessionID)
	if session.Status != SessionExpired {
		t.Fatalf("session status = %s", session.Status)
	}
	if processor.JudgeCalls() != 0 {
		t.Fatalf("judge calls = %d", processor.JudgeCalls())
	}
	if _, ok := repository.Idempotency("usr_actor", "idem-judge"); ok {
		t.Fatal("expired judge reservation was not released")
	}
}

func TestSolveFailureLeavesNoHalfRecord(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{
		solveFn: func(context.Context, SolveAIRequest) (SolveAIResult, error) {
			return SolveAIResult{}, context.Canceled
		},
	}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))

	if _, err := service.Solve(context.Background(), validSolveInput()); !errors.Is(err, context.Canceled) {
		t.Fatalf("error = %v, want context.Canceled", err)
	}
	if repository.ProblemCount() != 0 {
		t.Fatalf("problem count = %d", repository.ProblemCount())
	}
	if _, ok := repository.Idempotency("usr_actor", "idem-solve"); ok {
		t.Fatal("failed solve reservation was not released")
	}
}

func TestJudgeFailureMarksFailedAndPreservesSolve(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{
		solveFn: func(context.Context, SolveAIRequest) (SolveAIResult, error) {
			return SolveAIResult{
				RawQuestionText:  "证明勾股定理",
				QuestionText:     "证明勾股定理",
				Answer:           "按直角三角形三边关系证明。",
				Analysis:         "示例解析",
				KnowledgeTags:    []string{"几何"},
				ResultSource:     ResultSourceServerAI,
				CorrectionSource: CorrectionSourceNone,
			}, nil
		},
	}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	solved, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("Solve() error = %v", err)
	}
	processor.SetJudgeError(errors.New("judge unavailable"))

	if _, err := service.Judge(context.Background(), validJudgeInput(solved.JudgeSessionID)); err == nil {
		t.Fatal("Judge() error = nil")
	}
	problem, _ := repository.Problem("usr_actor", "00000000000000000000000004", solved.ProblemRecordID)
	if problem.Mode != ModeSolve || problem.IsCorrect != nil {
		t.Fatalf("problem = %#v", problem)
	}
	session, _ := repository.Session("usr_actor", "00000000000000000000000004", solved.JudgeSessionID)
	if session.Status != SessionFailed {
		t.Fatalf("session status = %s", session.Status)
	}
	if _, ok := repository.Idempotency("usr_actor", "idem-judge"); ok {
		t.Fatal("failed judge reservation was not released")
	}
}

func TestSolveFallsBackToDeterministicRuleAndDoesNotPersistAnswer(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{
		solveFn: func(context.Context, SolveAIRequest) (SolveAIResult, error) {
			return SolveAIResult{}, errors.New("ai unavailable")
		},
	}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))

	result, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("Solve() error = %v", err)
	}
	if result.ResultSource != ResultSourceRule || result.Solution.Answer != "2" {
		t.Fatalf("result = %#v", result)
	}
	problem, ok := repository.Problem("usr_actor", "00000000000000000000000004", result.ProblemRecordID)
	if !ok {
		t.Fatal("problem record missing")
	}
	if problem.AnswerText != "" {
		t.Fatalf("temporary answer leaked into business_db: %#v", problem)
	}
}

func TestJudgeFallsBackToDeterministicRuleWhenAIUnavailable(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	solved, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("Solve() error = %v", err)
	}
	processor.SetJudgeError(errors.New("judge unavailable"))

	result, err := service.Judge(context.Background(), validJudgeInput(solved.JudgeSessionID))
	if err != nil {
		t.Fatalf("Judge() error = %v", err)
	}
	if result.ResultSource != ResultSourceRule || !result.IsCorrect || result.Score != 100 {
		t.Fatalf("result = %#v", result)
	}
	problem, _ := repository.Problem("usr_actor", "00000000000000000000000004", solved.ProblemRecordID)
	if problem.AnswerText != "" {
		t.Fatalf("temporary answer leaked into business_db: %#v", problem)
	}
}

func TestSolveValidatesInputBeforeCreatingReservation(t *testing.T) {
	repository := newTestRepository()
	processor := &fakeProcessor{}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	input := validSolveInput()
	input.Image = nil
	input.MimeType = ""
	input.ClientOCRText = ""

	if _, err := service.Solve(context.Background(), input); !errors.Is(err, ErrInvalidImage) {
		t.Fatalf("error = %v, want ErrInvalidImage", err)
	}
	if _, ok := repository.Idempotency("usr_actor", input.IdempotencyKey); ok {
		t.Fatal("invalid input created an idempotency reservation")
	}
}

func newTestRepository() *photofake.Repository {
	repository := photofake.NewRepository()
	repository.SetActiveSpace("usr_actor", "00000000000000000000000004")
	return repository
}

func newTestService(
	t *testing.T,
	repository Repository,
	processor Processor,
	now *time.Time,
	nextID func() (string, error),
) Service {
	t.Helper()
	service, err := NewService(
		repository,
		processor,
		WithClock(func() time.Time { return *now }),
		WithIDGenerator(nextID),
	)
	if err != nil {
		t.Fatalf("NewService() error = %v", err)
	}
	return service
}

func sequenceIDs(values ...string) func() (string, error) {
	var mu sync.Mutex
	index := 0
	return func() (string, error) {
		mu.Lock()
		defer mu.Unlock()
		if index >= len(values) {
			return "", errors.New("test id sequence exhausted")
		}
		value := values[index]
		index++
		return "000000000000000000000000" + value, nil
	}
}

func validSolveInput() SolveInput {
	return SolveInput{
		ActorUserID:    "usr_actor",
		IdempotencyKey: "idem-solve",
		RequestID:      "req-solve",
		Image:          []byte("question-image"),
		MimeType:       "image/png",
		ClientOCRText:  "求 1+1",
	}
}

func validJudgeInput(sessionID string) JudgeInput {
	return JudgeInput{
		ActorUserID:    "usr_actor",
		IdempotencyKey: "idem-judge",
		RequestID:      "req-judge",
		JudgeSessionID: sessionID,
		Image:          []byte("answer-image"),
		MimeType:       "image/png",
		ClientOCRText:  "1+1=2",
	}
}

type fakeProcessor struct {
	mu             sync.Mutex
	solveCalls     int
	judgeCalls     int
	referenceCalls int
	solveFn        func(context.Context, SolveAIRequest) (SolveAIResult, error)
	judgeFn        func(context.Context, JudgeAIRequest) (JudgeAIResult, error)
	referenceFn    func(context.Context, ReferenceRequest) (ReferenceResult, error)
}

func (f *fakeProcessor) Solve(ctx context.Context, request SolveAIRequest) (SolveAIResult, error) {
	f.mu.Lock()
	f.solveCalls++
	fn := f.solveFn
	f.mu.Unlock()
	if fn != nil {
		return fn(ctx, request)
	}
	return SolveAIResult{
		RawQuestionText:  "求 1＋1",
		QuestionText:     "求 1+1",
		Answer:           "2",
		Analysis:         "1+1=2",
		KnowledgeTags:    []string{"加法"},
		JudgeSessionID:   request.JudgeSessionID,
		ResultSource:     ResultSourceServerAI,
		CorrectionSource: CorrectionSourceServerHarness,
		CorrectionConfidence: func() *float64 {
			value := 0.98
			return &value
		}(),
	}, nil
}

func (f *fakeProcessor) SolveStream(
	ctx context.Context,
	request SolveAIRequest,
	emit StreamEmitter,
) (SolveAIResult, error) {
	if err := emit(StreamEvent{Event: "progress", Stage: "ocr"}); err != nil {
		return SolveAIResult{}, err
	}
	if err := emit(StreamEvent{
		Event: "delta",
		Stage: "answer",
		Field: "analysis",
		Delta: "1+1=2",
	}); err != nil {
		return SolveAIResult{}, err
	}
	return f.Solve(ctx, request)
}

func (f *fakeProcessor) LoadReference(
	ctx context.Context,
	request ReferenceRequest,
) (ReferenceResult, error) {
	f.mu.Lock()
	f.referenceCalls++
	fn := f.referenceFn
	f.mu.Unlock()
	if fn != nil {
		return fn(ctx, request)
	}
	return ReferenceResult{
		QuestionText:  "求 1+1",
		Answer:        "2",
		Analysis:      "1+1=2",
		KnowledgeTags: []string{"加法"},
	}, nil
}

func (f *fakeProcessor) Judge(ctx context.Context, request JudgeAIRequest) (JudgeAIResult, error) {
	f.mu.Lock()
	f.judgeCalls++
	fn := f.judgeFn
	f.mu.Unlock()
	if fn != nil {
		return fn(ctx, request)
	}
	return defaultJudgeResult(), nil
}

func (f *fakeProcessor) JudgeStream(
	ctx context.Context,
	request JudgeAIRequest,
	emit StreamEmitter,
) (JudgeAIResult, error) {
	if err := emit(StreamEvent{Event: "progress", Stage: "judge"}); err != nil {
		return JudgeAIResult{}, err
	}
	return f.Judge(ctx, request)
}

func (f *fakeProcessor) SolveCalls() int {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.solveCalls
}

func (f *fakeProcessor) ReferenceCalls() int {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.referenceCalls
}

func (f *fakeProcessor) JudgeCalls() int {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.judgeCalls
}

func (f *fakeProcessor) SetJudgeError(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.judgeFn = func(context.Context, JudgeAIRequest) (JudgeAIResult, error) {
		return JudgeAIResult{}, err
	}
}

func defaultJudgeResult() JudgeAIResult {
	return JudgeAIResult{
		IsCorrect:     true,
		Score:         100,
		ErrorType:     "NONE",
		Explanation:   "计算正确",
		Analysis:      "答案与题目一致",
		KnowledgeTags: []string{"加法"},
		ResultSource:  ResultSourceServerAI,
	}
}
