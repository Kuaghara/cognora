package wrongbook

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	mysqldriver "github.com/go-sql-driver/mysql"
)

func TestAddOrIncrementStoresDerivedPublicID(t *testing.T) {
	repository, mock, closeDB := newWrongBookMySQLMock(t)
	defer closeDB()
	item := Entry{
		ItemID:         "manual_1",
		KnowledgeTag:   "线性代数",
		Source:         SourceManual,
		SourceRecordID: "manual_1",
		QuestionText:   "求特征值",
		WrongAnswer:    "错误答案",
		CorrectAnswer:  "正确答案",
		Priority:       4,
	}

	mock.ExpectBegin()
	mock.ExpectQuery(`SELECT u.id,s.id FROM users u`).
		WithArgs("USER00000000000000000000001", "SPACE0000000000000000000001").
		WillReturnRows(sqlmock.NewRows([]string{"id", "id"}).AddRow(12, 13))
	mock.ExpectQuery(`SELECT id,public_id FROM wrong_book`).
		WithArgs(sqlmock.AnyArg(), "manual_1").
		WillReturnRows(sqlmock.NewRows([]string{"id", "public_id"}))
	mock.ExpectExec(`INSERT INTO wrong_book`).
		WithArgs(
			sqlmock.AnyArg(),
			sqlmock.AnyArg(),
			sqlmock.AnyArg(),
			"manual_1",
			"线性代数",
			"MANUAL",
			"manual_1",
			"求特征值",
			"错误答案",
			"正确答案",
			"",
			4,
		).
		WillReturnResult(sqlmock.NewResult(13, 1))
	mock.ExpectExec(`UPDATE wrong_book SET public_id=\? WHERE id=\?`).
		WithArgs("0012_0013", uint64(13)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec(`INSERT INTO knowledge_tags`).
		WithArgs(sqlmock.AnyArg(), "线性代数").
		WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectCommit()
	expectedEntry(mock, "manual_1", "0012_0013", SourceManual)

	created, err := repository.AddOrIncrement(
		context.Background(),
		"USER00000000000000000000001",
		"SPACE0000000000000000000001",
		item,
	)
	if err != nil {
		t.Fatal(err)
	}
	if created.PublicID != "0012_0013" {
		t.Fatalf("public ID = %q, want 0012_0013", created.PublicID)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestAddOrIncrementRetriesPlaceholderCollision(t *testing.T) {
	repository, mock, closeDB := newWrongBookMySQLMock(t)
	defer closeDB()
	item := Entry{
		ItemID:         "manual_1",
		KnowledgeTag:   "线性代数",
		Source:         SourceManual,
		SourceRecordID: "manual_1",
		QuestionText:   "求特征值",
		Priority:       3,
	}
	actor := "USER00000000000000000000001"
	space := "SPACE0000000000000000000001"

	mock.ExpectBegin()
	mock.ExpectQuery(`SELECT u.id,s.id FROM users u`).WillReturnRows(
		sqlmock.NewRows([]string{"id", "id"}).AddRow(12, 13),
	)
	mock.ExpectQuery(`SELECT id,public_id FROM wrong_book`).WillReturnRows(
		sqlmock.NewRows([]string{"id", "public_id"}),
	)
	mock.ExpectExec(`INSERT INTO wrong_book`).WillReturnError(&mysqldriver.MySQLError{
		Number:  1062,
		Message: "duplicate placeholder",
	})
	mock.ExpectRollback()

	mock.ExpectBegin()
	mock.ExpectQuery(`SELECT u.id,s.id FROM users u`).WillReturnRows(
		sqlmock.NewRows([]string{"id", "id"}).AddRow(12, 13),
	)
	mock.ExpectQuery(`SELECT id,public_id FROM wrong_book`).WillReturnRows(
		sqlmock.NewRows([]string{"id", "public_id"}),
	)
	mock.ExpectExec(`INSERT INTO wrong_book`).WillReturnResult(sqlmock.NewResult(14, 1))
	mock.ExpectExec(`UPDATE wrong_book SET public_id=\? WHERE id=\?`).
		WithArgs("0012_0014", uint64(14)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec(`INSERT INTO knowledge_tags`).WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectCommit()
	expectedEntry(mock, "manual_1", "0012_0014", SourceManual)

	created, err := repository.AddOrIncrement(context.Background(), actor, space, item)
	if err != nil {
		t.Fatal(err)
	}
	if created.PublicID != "0012_0014" {
		t.Fatalf("public ID = %q, want 0012_0014", created.PublicID)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestAddOrIncrementMapsDerivedPublicIDUniqueConflict(t *testing.T) {
	repository, mock, closeDB := newWrongBookMySQLMock(t)
	defer closeDB()
	item := Entry{
		ItemID:         "item-1",
		KnowledgeTag:   "矩阵",
		Source:         SourcePhoto,
		SourceRecordID: "photo-1",
		QuestionText:   "题目",
		Priority:       3,
	}

	mock.ExpectBegin()
	mock.ExpectQuery(`SELECT u.id,s.id FROM users u`).WillReturnRows(
		sqlmock.NewRows([]string{"id", "id"}).AddRow(12, 13),
	)
	mock.ExpectQuery(`SELECT id,public_id FROM wrong_book`).WillReturnRows(
		sqlmock.NewRows([]string{"id", "public_id"}).AddRow(13, "0000_0000"),
	)
	mock.ExpectExec(`UPDATE wrong_book`).WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec(`UPDATE wrong_book SET public_id=\? WHERE id=\?`).WillReturnError(&mysqldriver.MySQLError{
		Number:  1062,
		Message: "duplicate public ID",
	})
	mock.ExpectRollback()

	_, err := repository.AddOrIncrement(
		context.Background(),
		"USER00000000000000000000001",
		"SPACE0000000000000000000001",
		item,
	)
	if !errors.Is(err, ErrConflict) {
		t.Fatalf("error = %v, want ErrConflict", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func newWrongBookMySQLMock(t *testing.T) (*MySQLRepository, sqlmock.Sqlmock, func()) {
	t.Helper()
	db, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	repository, err := NewMySQLRepository(db)
	if err != nil {
		t.Fatal(err)
	}
	return repository, mock, func() { _ = db.Close() }
}

func expectedEntry(mock sqlmock.Sqlmock, itemID, publicID string, source Source) {
	now := time.Date(2026, 11, 22, 2, 0, 0, 0, time.UTC)
	mock.ExpectQuery(`SELECT w.public_id`).WillReturnRows(
		sqlmock.NewRows([]string{
			"public_id",
			"user_public_id",
			"space_public_id",
			"item_id",
			"knowledge_tag",
			"source_type",
			"source_record_id",
			"question_text",
			"wrong_answer",
			"correct_answer",
			"note",
			"priority",
			"error_count",
			"is_deleted",
			"created_at",
			"updated_at",
		}).AddRow(
			publicID,
			"USER00000000000000000000001",
			"SPACE0000000000000000000001",
			itemID,
			"线性代数",
			string(source),
			itemID,
			"求特征值",
			"错误答案",
			"正确答案",
			"",
			3,
			1,
			false,
			now,
			now,
		),
	)
}
