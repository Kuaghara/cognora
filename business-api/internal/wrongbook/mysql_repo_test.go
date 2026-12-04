package wrongbook_test

import (
	"context"
	"database/sql"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook"
)

func newMockWrongRepo(t *testing.T) (*wrongbook.MySQLRepo, sqlmock.Sqlmock) {
	t.Helper()
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New() err = %v", err)
	}
	t.Cleanup(func() { _ = rawDB.Close() })
	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	repo, err := wrongbook.NewMySQLRepo(db)
	if err != nil {
		t.Fatalf("NewMySQLRepo() err = %v", err)
	}
	return repo, mock
}

func TestMySQLRepoAddOrMergeInsertAndUpsertTagInSingleTx(t *testing.T) {
	ctx := context.Background()
	repo, mock := newMockWrongRepo(t)
	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)

	mock.ExpectBegin()
	mock.ExpectQuery(`SELECT u\.id AS user_id, s\.id AS space_id`).
		WithArgs("user-1", "space-1").
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(12, 20))
	mock.ExpectQuery(`SELECT id, public_id FROM wrong_book`).
		WithArgs(uint64(12), "photo_01").
		WillReturnError(sql.ErrNoRows)
	mock.ExpectExec(`INSERT INTO wrong_book`).
		WillReturnResult(sqlmock.NewResult(13, 1))
	mock.ExpectExec(`UPDATE wrong_book SET public_id = \? WHERE id = \?`).
		WithArgs("0012_0013", uint64(13)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec(`INSERT INTO knowledge_tags`).
		WithArgs(uint64(12), "微积分").
		WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectQuery(`SELECT w\.public_id, u\.public_id AS user_public_id`).
		WithArgs(uint64(13)).
		WillReturnRows(sqlmock.NewRows([]string{
			"public_id", "user_public_id", "space_public_id", "item_id",
			"knowledge_tag", "source_type", "source_record_id", "question_text",
			"wrong_answer", "correct_answer", "note", "priority",
			"error_count", "is_deleted", "created_at", "updated_at",
		}).AddRow(
			"0012_0013", "user-1", "space-1", "photo_01",
			"微积分", "PHOTO", "prob_01", "q", "w", "c", "", 3, 1, false, now, now,
		))
	mock.ExpectCommit()

	saved, err := repo.AddOrMerge(ctx, "user-1", "space-1", wrongbook.Entry{
		ItemID:         "photo_01",
		KnowledgeTag:   "微积分",
		Source:         wrongbook.SourcePhoto,
		SourceRecordID: "prob_01",
		QuestionText:   "q",
		WrongAnswer:    "w",
		CorrectAnswer:  "c",
		Priority:       3,
	})
	if err != nil {
		t.Fatalf("AddOrMerge() err = %v", err)
	}
	if saved.PublicID != "0012_0013" || saved.ErrorCount != 1 {
		t.Fatalf("unexpected saved entry: %+v", saved)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet expectations: %v", err)
	}
}
