package photo_test

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/photo"
)

func newMockPhotoRepo(t *testing.T) (*photo.MySQLRepo, sqlmock.Sqlmock) {
	t.Helper()
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New() err = %v", err)
	}
	t.Cleanup(func() { _ = rawDB.Close() })
	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	repo, err := photo.NewMySQLRepo(db)
	if err != nil {
		t.Fatalf("NewMySQLRepo() err = %v", err)
	}
	return repo, mock
}

func TestMySQLRepoCreateSolvedSingleTx(t *testing.T) {
	ctx := context.Background()
	repo, mock := newMockPhotoRepo(t)
	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	pid := cognorautil.NewPublicID()
	sid := cognorautil.NewPublicID()

	mock.ExpectBegin()
	mock.ExpectQuery(`SELECT u\.id AS user_id, s\.id AS space_id`).
		WithArgs("user-1", "space-1").
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(10, 20))
	mock.ExpectExec(`INSERT INTO problem_records`).
		WillReturnResult(sqlmock.NewResult(101, 1))
	mock.ExpectExec(`INSERT INTO photo_judge_sessions`).
		WillReturnResult(sqlmock.NewResult(201, 1))
	mock.ExpectCommit()

	rec, sess, err := repo.CreateSolved(ctx, photo.ProblemRecord{
		PublicID:         pid,
		UserID:           "user-1",
		SpaceID:          "space-1",
		QuestionText:     "1+1=?",
		CorrectionSource: photo.CorrNone,
		KnowledgeTags:    []string{"基础运算"},
		ResultSource:     photo.SourceServerAI,
	}, photo.JudgeSession{
		PublicID:     sid,
		UserID:       "user-1",
		SpaceID:      "space-1",
		QuestionText: "1+1=?",
		ExpiresAt:    now.Add(30 * time.Minute),
	})
	if err != nil {
		t.Fatalf("CreateSolved() err = %v", err)
	}
	if rec.Mode != photo.ModeSolve || rec.AnswerText != "" || sess.Status != photo.StatusSolved {
		t.Fatalf("unexpected outputs: rec=%+v sess=%+v", rec, sess)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet expectations: %v", err)
	}
}

func TestMySQLRepoClaimSessionExpiredMarksExpired(t *testing.T) {
	ctx := context.Background()
	repo, mock := newMockPhotoRepo(t)
	now := time.Date(2026, 12, 4, 13, 0, 0, 0, time.UTC)
	sid := cognorautil.NewPublicID()
	pid := cognorautil.NewPublicID()

	mock.ExpectBegin()
	mock.ExpectQuery(`SELECT j\.id, j\.public_id`).
		WithArgs(sid, "user-1", "space-1").
		WillReturnRows(sqlmock.NewRows([]string{
			"id", "public_id", "user_public_id", "space_public_id",
			"problem_record_id", "problem_public_id", "question_text",
			"status", "expires_at", "created_at", "updated_at",
		}).AddRow(1, sid, "user-1", "space-1", 101, pid, "q", "SOLVED", now.Add(-time.Minute), now.Add(-31*time.Minute), now))
	mock.ExpectExec(`UPDATE photo_judge_sessions SET status = 'EXPIRED'`).
		WithArgs(uint64(1)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	_, _, err := repo.ClaimSession(ctx, "user-1", "space-1", sid, now)
	if !errors.Is(err, photo.ErrPhotoRefExpired) {
		t.Fatalf("ClaimSession() err = %v, want ErrPhotoRefExpired", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet expectations: %v", err)
	}
}
