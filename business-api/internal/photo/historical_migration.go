package photo

import (
	"context"
	"errors"
	"fmt"
)

// HistoricalMigration performs the ordered, retry-safe export of legacy
// PhotoSolve reference answers and the final business_db redaction.
type HistoricalMigration struct {
	repository Repository
	restorer   ReferenceRestorer
}

// NewHistoricalMigration validates the migration dependencies.
func NewHistoricalMigration(
	repository Repository,
	restorer ReferenceRestorer,
) (*HistoricalMigration, error) {
	if repository == nil {
		return nil, errors.New("photo historical migration repository is required")
	}
	if restorer == nil {
		return nil, errors.New("photo historical migration reference restorer is required")
	}
	return &HistoricalMigration{repository: repository, restorer: restorer}, nil
}

// Run executes preflight, ai-redis staging, snapshot redaction, answer cleanup,
// and a final no-leak assertion. Every phase is safe to retry.
func (m *HistoricalMigration) Run(ctx context.Context) (HistoricalPhotoMigrationReport, error) {
	historical, ok := m.repository.(HistoricalMigrationRepository)
	if !ok {
		return HistoricalPhotoMigrationReport{}, errors.Join(
			ErrHistoricalMigrationRequired,
			errors.New("photo repository does not implement staged historical migration"),
		)
	}
	report, err := historical.PreflightHistoricalPhotoSolve(ctx)
	if err != nil {
		return report, err
	}
	references, err := historical.ReadHistoricalPhotoReferences(ctx)
	if err != nil {
		return report, err
	}
	for _, item := range references {
		if item.RecoveryMode != HistoricalPhotoReplayReference {
			continue
		}
		if err := m.restorer.RestoreReference(ctx, ReferenceRestore{
			RequestID:       fmt.Sprintf("photo-migration-%s", item.ProblemRecordID),
			ProblemRecordID: item.ProblemRecordID,
			JudgeSessionID:  item.JudgeSessionID,
			ActorUserID:     item.ActorUserID,
			SpaceID:         item.SpaceID,
			QuestionText:    item.QuestionText,
			Answer:          item.Answer,
			Analysis:        item.Analysis,
			KnowledgeTags:   append([]string(nil), item.KnowledgeTags...),
			ResultSource:    item.ResultSource,
			ExpiresAt:       item.ExpiresAt,
		}); err != nil {
			return report, &HistoricalPhotoMigrationError{
				Stage: HistoricalPhotoStageStaged,
				Message: fmt.Sprintf(
					"cannot restore temporary solution for problem %s: %v",
					item.ProblemRecordID,
					err,
				),
				Count: 1,
			}
		}
	}
	if redactor, ok := historical.(interface {
		RedactHistoricalPhotoSolveWithReferences(context.Context, []HistoricalPhotoReference) (HistoricalPhotoMigrationReport, error)
	}); ok {
		report, err = redactor.RedactHistoricalPhotoSolveWithReferences(ctx, references)
		if err != nil {
			return report, err
		}
	} else {
		redacted, err := historical.RedactHistoricalPhotoSolve(ctx, references)
		if err != nil {
			return report, err
		}
		report = redacted
	}
	if err != nil {
		return report, err
	}
	cleared, err := historical.ClearHistoricalProblemAnswers(ctx)
	if err != nil {
		return report, err
	}
	report.ProblemsCleared = cleared
	if _, err := historical.AssertHistoricalPhotoSolveClean(ctx); err != nil {
		return report, err
	}
	if _, err := historical.PurgeHistoricalPhotoReferences(ctx); err != nil {
		return report, err
	}
	return report, nil
}
