package photo

import (
	"context"
	"errors"
	"testing"
	"time"
)

type historicalMigrationFakeRepository struct {
	references  []HistoricalPhotoReference
	restored    int
	cleared     int
	redacted    int
	purged      int
	assertError error
}

func (r *historicalMigrationFakeRepository) PreflightHistoricalPhotoSolve(context.Context) (HistoricalPhotoMigrationReport, error) {
	return HistoricalPhotoMigrationReport{SnapshotsScanned: len(r.references)}, nil
}

func (r *historicalMigrationFakeRepository) ReadHistoricalPhotoReferences(context.Context) ([]HistoricalPhotoReference, error) {
	return append([]HistoricalPhotoReference(nil), r.references...), nil
}

func (r *historicalMigrationFakeRepository) MarkHistoricalPhotoReferencesRestored(context.Context, []HistoricalPhotoReference) error {
	r.restored++
	return nil
}

func (r *historicalMigrationFakeRepository) RedactHistoricalPhotoSolve(
	_ context.Context,
	references []HistoricalPhotoReference,
) (HistoricalPhotoMigrationReport, error) {
	r.redacted++
	report := HistoricalPhotoMigrationReport{SnapshotsScanned: len(references)}
	for _, item := range references {
		if item.RecoveryMode == HistoricalPhotoReplayReference {
			report.ReferencesSaved++
		} else if item.RecoveryMode == HistoricalPhotoReplayTombstone {
			report.Tombstones++
		}
	}
	return report, nil
}

func (r *historicalMigrationFakeRepository) ClearHistoricalProblemAnswers(context.Context) (int, error) {
	r.cleared++
	return 2, nil
}

func (r *historicalMigrationFakeRepository) AssertHistoricalPhotoSolveClean(context.Context) (HistoricalPhotoMigrationReport, error) {
	return HistoricalPhotoMigrationReport{}, r.assertError
}

func (r *historicalMigrationFakeRepository) PurgeHistoricalPhotoReferences(context.Context) (int, error) {
	r.purged++
	return 1, nil
}

type historicalMigrationFakeRestorer struct {
	requests []ReferenceRestore
	err      error
}

func (r *historicalMigrationFakeRestorer) RestoreReference(_ context.Context, request ReferenceRestore) error {
	r.requests = append(r.requests, request)
	return r.err
}

type historicalMigrationRepositoryAdapter struct {
	Repository
	*historicalMigrationFakeRepository
}

func TestHistoricalMigrationStagesThenRedactsAndCleansAnswers(t *testing.T) {
	fake := &historicalMigrationFakeRepository{references: []HistoricalPhotoReference{
		{
			Key: "recoverable", ProblemRecordID: "P0000000000000000000000001",
			JudgeSessionID: "J0000000000000000000000001", QuestionText: "1+1",
			Answer: "2", Analysis: "加法", KnowledgeTags: []string{"算术"},
			ResultSource: ResultSourceServerAI, ExpiresAt: time.Now().UTC().Add(time.Hour),
			ActorUserID: "U0000000000000000000000001", SpaceID: "S0000000000000000000000001",
			RecoveryMode: HistoricalPhotoReplayReference,
		},
		{
			Key: "tombstone", ProblemRecordID: "P0000000000000000000000002",
			JudgeSessionID: "J0000000000000000000000002", QuestionText: "x?",
			ResultSource: ResultSourceServerAI, ExpiresAt: time.Now().UTC().Add(-time.Hour),
			ActorUserID: "U0000000000000000000000001", SpaceID: "S0000000000000000000000001",
			RecoveryMode: HistoricalPhotoReplayTombstone,
		},
	}}
	restorer := &historicalMigrationFakeRestorer{}
	migration, err := NewHistoricalMigration(
		historicalMigrationRepositoryAdapter{Repository: &mysqlRepositoryNoop{}, historicalMigrationFakeRepository: fake},
		restorer,
	)
	if err != nil {
		t.Fatalf("NewHistoricalMigration() error = %v", err)
	}
	report, err := migration.Run(context.Background())
	if err != nil {
		t.Fatalf("Run() error = %v", err)
	}
	if report.ReferencesSaved != 1 || report.Tombstones != 1 || report.ProblemsCleared != 2 {
		t.Fatalf("report = %#v", report)
	}
	if len(restorer.requests) != 1 || restorer.requests[0].Answer != "2" {
		t.Fatalf("restore requests = %#v", restorer.requests)
	}
	if fake.restored != 0 || fake.redacted != 1 || fake.cleared != 1 || fake.purged != 1 {
		t.Fatalf("stages = %#v", fake)
	}
}

func TestHistoricalMigrationFailsClosedWhenAssertionFindsLeak(t *testing.T) {
	fake := &historicalMigrationFakeRepository{
		assertError: &HistoricalPhotoMigrationError{
			Stage: HistoricalPhotoStageAssert, Message: "answer_text remains", Count: 1,
		},
	}
	migration, err := NewHistoricalMigration(
		historicalMigrationRepositoryAdapter{Repository: &mysqlRepositoryNoop{}, historicalMigrationFakeRepository: fake},
		&historicalMigrationFakeRestorer{},
	)
	if err != nil {
		t.Fatalf("NewHistoricalMigration() error = %v", err)
	}
	if _, err := migration.Run(context.Background()); !errors.Is(err, fake.assertError) {
		t.Fatalf("Run() error = %v", err)
	}
}

type mysqlRepositoryNoop struct{ Repository }

func (mysqlRepositoryNoop) ResolveActiveSpaceID(context.Context, string) (string, error) {
	return "", nil
}
func (mysqlRepositoryNoop) ClaimIdempotency(context.Context, string, IdempotencyRecord) (IdempotencyClaim, error) {
	return IdempotencyClaim{}, nil
}
func (mysqlRepositoryNoop) ReleaseIdempotency(context.Context, string, string, string) error {
	return nil
}
func (mysqlRepositoryNoop) CompleteSolve(context.Context, string, string, ProblemRecord, JudgeSession, IdempotencyRecord) error {
	return nil
}
func (mysqlRepositoryNoop) BeginJudge(context.Context, string, string, string, IdempotencyRecord, time.Time) (JudgeContext, error) {
	return JudgeContext{}, nil
}
func (mysqlRepositoryNoop) CompleteJudge(context.Context, string, string, ProblemRecord, JudgeSession, IdempotencyRecord) error {
	return nil
}
func (mysqlRepositoryNoop) FailJudge(context.Context, string, string, string, time.Time) error {
	return nil
}
func (mysqlRepositoryNoop) ExpireJudgeSessions(context.Context, time.Time, int) (int, error) {
	return 0, nil
}
