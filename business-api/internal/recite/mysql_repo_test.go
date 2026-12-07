package recite_test

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	mysqldriver "github.com/go-sql-driver/mysql"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
)

func newMockReciteRepo(t *testing.T) (*recite.MySQLRepo, sqlmock.Sqlmock) {
	t.Helper()
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New() err = %v", err)
	}
	t.Cleanup(func() { _ = rawDB.Close() })
	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	repo, err := recite.NewMySQLRepo(db)
	if err != nil {
		t.Fatalf("NewMySQLRepo() err = %v", err)
	}
	return repo, mock
}

func TestMySQLRepoConfirmSessionSingleTx(t *testing.T) {
	ctx := context.Background()
	repo, mock := newMockReciteRepo(t)
	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	sid := cognorautil.NewPublicID()
	aid := cognorautil.NewPublicID()
	rid := cognorautil.NewPublicID()
	conf := 0.95

	mock.ExpectBegin()
	mock.ExpectQuery(`SELECT s\.id, s\.public_id`).
		WithArgs(sid, "user-1", "space-1").
		WillReturnRows(sqlmock.NewRows([]string{
			"id", "public_id", "user_id", "space_id", "article_id",
			"article_public_id", "status", "article_title", "target_text",
			"started_at", "expires_at", "finish_started_at",
		}).AddRow(5, sid, 10, 20, 30, aid, "FINISHED", "千字文", "天地玄黄", now.Add(-time.Minute), now.Add(29*time.Minute), nil))
	mock.ExpectQuery(`SELECT r\.public_id`).
		WithArgs(uint64(10), uint64(20), "idem-hash").
		WillReturnRows(sqlmock.NewRows([]string{"public_id"}))
	mock.ExpectExec(`INSERT INTO recite_records`).
		WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectExec(`UPDATE recite_check_sessions`).
		WithArgs(now, uint64(5)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	got, err := repo.ConfirmSession(ctx, "user-1", "space-1", recite.Record{
		PublicID:           rid,
		UserID:             "user-1",
		SpaceID:            "space-1",
		ArticlePublicID:    aid,
		SessionID:          sid,
		IdempotencyKeyHash: "idem-hash",
		RequestHash:        "req-hash",
		ArticleTitle:       "千字文",
		TargetText:         "天地玄黄",
		ASRText:            "天地玄黄",
		NormalizedASRText:  "天地玄黄",
		ASRConfidence:      &conf,
		Accuracy:           100,
		MissingWords:       []string{},
		WrongWords:         []string{},
		LowConfidenceWords: []string{},
		Suggestion:         "背诵完整，继续保持。",
		LowAccuracy:        false,
		ComparisonVersion:  recite.ComparisonVersion,
		SuggestionSource:   recite.SuggestionRule,
	}, now)
	if err != nil {
		t.Fatalf("ConfirmSession() err = %v", err)
	}
	if got.PublicID != rid {
		t.Fatalf("record id = %s, want %s", got.PublicID, rid)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet expectations: %v", err)
	}
}

func TestMySQLRepoConfirmSessionDuplicateMapsTo4092(t *testing.T) {
	ctx := context.Background()
	repo, mock := newMockReciteRepo(t)
	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	sid := cognorautil.NewPublicID()
	aid := cognorautil.NewPublicID()
	rid := cognorautil.NewPublicID()

	mock.ExpectBegin()
	mock.ExpectQuery(`SELECT s\.id, s\.public_id`).
		WithArgs(sid, "user-1", "space-1").
		WillReturnRows(sqlmock.NewRows([]string{
			"id", "public_id", "user_id", "space_id", "article_id",
			"article_public_id", "status", "article_title", "target_text",
			"started_at", "expires_at", "finish_started_at",
		}).AddRow(5, sid, 10, 20, 30, aid, "FINISHED", "千字文", "天地玄黄",
			now.Add(-time.Minute), now.Add(29*time.Minute), nil))
	mock.ExpectQuery(`SELECT r\.public_id`).
		WithArgs(uint64(10), uint64(20), "idem-hash").
		WillReturnRows(sqlmock.NewRows([]string{"public_id"}))
	mock.ExpectExec(`INSERT INTO recite_records`).
		WillReturnError(&mysqldriver.MySQLError{Number: 1062, Message: "Duplicate entry"})
	mock.ExpectQuery(`SELECT r\.public_id`).
		WithArgs(uint64(10), uint64(20), "idem-hash").
		WillReturnRows(sqlmock.NewRows([]string{"public_id"}))
	mock.ExpectRollback()

	_, err := repo.ConfirmSession(ctx, "user-1", "space-1", recite.Record{
		PublicID:           rid,
		UserID:             "user-1",
		SpaceID:            "space-1",
		ArticlePublicID:    aid,
		SessionID:          sid,
		IdempotencyKeyHash: "idem-hash",
		RequestHash:        "req-hash",
		ArticleTitle:       "千字文",
		TargetText:         "天地玄黄",
		ASRText:            "天地玄黄",
		NormalizedASRText:  "天地玄黄",
		Accuracy:           100,
		ComparisonVersion:  recite.ComparisonVersion,
		SuggestionSource:   recite.SuggestionRule,
	}, now)
	if !errors.Is(err, recite.ErrIdempotencyConflict) {
		t.Fatalf("duplicate insert err = %v, want ErrIdempotencyConflict (4092)", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet expectations: %v", err)
	}
}
