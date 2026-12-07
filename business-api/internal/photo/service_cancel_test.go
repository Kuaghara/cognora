package photo_test

import (
	"context"
	"errors"
	"testing"
	"time"

	. "github.com/Kuaghara/complection/business-api/internal/photo"
)

func TestJudgeCancellationMarksFailedAndPreservesSolve(t *testing.T) {
	repository := newTestRepository()
	started := make(chan struct{})
	processor := &fakeProcessor{
		judgeFn: func(ctx context.Context, _ JudgeAIRequest) (JudgeAIResult, error) {
			close(started)
			<-ctx.Done()
			return JudgeAIResult{}, ctx.Err()
		},
	}
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	service := newTestService(t, repository, processor, &now, sequenceIDs("01", "02"))
	solved, err := service.Solve(context.Background(), validSolveInput())
	if err != nil {
		t.Fatalf("Solve() error = %v", err)
	}

	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	go func() {
		_, judgeErr := service.Judge(ctx, validJudgeInput(solved.JudgeSessionID))
		done <- judgeErr
	}()
	select {
	case <-started:
	case <-time.After(2 * time.Second):
		t.Fatal("judge did not reach processor")
	}
	cancel()
	if err := <-done; !errors.Is(err, context.Canceled) {
		t.Fatalf("Judge() error = %v, want context.Canceled", err)
	}

	problem, _ := repository.Problem("usr_actor", "00000000000000000000000004", solved.ProblemRecordID)
	if problem.Mode != ModeSolve || problem.IsCorrect != nil || problem.Score != nil {
		t.Fatalf("problem = %#v", problem)
	}
	session, _ := repository.Session("usr_actor", "00000000000000000000000004", solved.JudgeSessionID)
	if session.Status != SessionFailed {
		t.Fatalf("session status = %s", session.Status)
	}
	if _, ok := repository.Idempotency("usr_actor", "idem-judge"); ok {
		t.Fatal("cancelled judge reservation was not released")
	}
}
