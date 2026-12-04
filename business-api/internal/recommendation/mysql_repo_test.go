package recommendation

import (
	"context"
	"database/sql"
	"errors"
	"regexp"
	"testing"
	"time"

	sqlmock "github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
)

func newMockRepo(t *testing.T) (*MySQLRepo, sqlmock.Sqlmock, func()) {
	t.Helper()
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New failed: %v", err)
	}
	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 10, 0, 0, 0, time.UTC)}
	repo, err := NewMySQLRepo(db, clk)
	if err != nil {
		_ = rawDB.Close()
		t.Fatalf("NewMySQLRepo failed: %v", err)
	}
	return repo, mock, func() { _ = rawDB.Close() }
}

func TestMySQLRepoListAndDelete(t *testing.T) {
	repo, mock, cleanup := newMockRepo(t)
	defer cleanup()

	now := time.Date(2026, 12, 4, 10, 0, 0, 0, time.UTC)
	cols := []string{
		"public_id", "group_id", "user_public_id", "space_public_id",
		"knowledge_tag", "knowledge_tags_json", "question", "answer_text",
		"reason", "priority", "source", "created_at",
	}
	mock.ExpectQuery(regexp.QuoteMeta("ORDER BY r.priority DESC, r.created_at DESC, r.id DESC")).
		WithArgs("u1", "s1", 50).
		WillReturnRows(sqlmock.NewRows(cols).AddRow(
			"rec1", "grp1", "u1", "s1",
			"极限", `["极限","微积分"]`, "求极限", "答案为 1",
			"薄弱点", 5, "AI", now,
		))

	items, err := repo.List(context.Background(), "u1", "s1", 0)
	if err != nil {
		t.Fatalf("List failed: %v", err)
	}
	if len(items) != 1 || items[0].PublicID != "rec1" || len(items[0].KnowledgeTags) != 2 {
		t.Fatalf("unexpected items: %+v", items)
	}

	mock.ExpectExec(regexp.QuoteMeta("DELETE r FROM recommendations r")).
		WithArgs("u1", "s1", "rec1").
		WillReturnResult(sqlmock.NewResult(0, 1))
	if err := repo.Delete(context.Background(), "u1", "s1", "rec1"); err != nil {
		t.Fatalf("Delete failed: %v", err)
	}

	mock.ExpectExec(regexp.QuoteMeta("DELETE r FROM recommendations r")).
		WithArgs("u1", "s1", "missing").
		WillReturnResult(sqlmock.NewResult(0, 0))
	if err := repo.Delete(context.Background(), "u1", "s1", "missing"); !errors.Is(err, ErrNotFound) {
		t.Fatalf("Delete missing err = %v, want ErrNotFound", err)
	}

	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet SQL expectations: %v", err)
	}
}

func TestMySQLRepoSaveBatchAtomicEviction(t *testing.T) {
	repo, mock, cleanup := newMockRepo(t)
	defer cleanup()

	now := time.Date(2026, 12, 4, 10, 0, 0, 0, time.UTC)
	items := []Item{
		{
			PublicID:      "p1",
			GroupID:       "g1",
			KnowledgeTag:  "高数",
			KnowledgeTags: []string{"高数"},
			Question:      "Q1",
			AnswerText:    "A1",
			Reason:        "R1",
			Priority:      4,
			Source:        SourceAI,
		},
		{
			PublicID:      "p2",
			GroupID:       "g1",
			KnowledgeTag:  "高数",
			KnowledgeTags: []string{"高数"},
			Question:      "Q2",
			AnswerText:    "A2",
			Reason:        "R2",
			Priority:      5,
			Source:        SourceAI,
		},
	}

	mock.ExpectBegin()
	mock.ExpectQuery(regexp.QuoteMeta("FOR UPDATE")).
		WithArgs("u1", "s1").
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(uint64(11), uint64(22)))
	mock.ExpectExec(regexp.QuoteMeta("INSERT INTO recommendations")).
		WillReturnResult(sqlmock.NewResult(101, 2))
	mock.ExpectQuery(regexp.QuoteMeta("SELECT COUNT(id) FROM recommendations")).
		WithArgs(uint64(11), uint64(22)).
		WillReturnRows(sqlmock.NewRows([]string{"count"}).AddRow(52))
	mock.ExpectQuery(regexp.QuoteMeta("ORDER BY priority ASC, created_at ASC, id ASC")).
		WithArgs(uint64(11), uint64(22), 2).
		WillReturnRows(sqlmock.NewRows([]string{"id"}).AddRow(uint64(1)).AddRow(uint64(2)))
	mock.ExpectExec(regexp.QuoteMeta("DELETE FROM recommendations WHERE user_id = ? AND space_id = ? AND id IN (?, ?)")).
		WithArgs(uint64(11), uint64(22), uint64(1), uint64(2)).
		WillReturnResult(sqlmock.NewResult(0, 2))
	mock.ExpectCommit()

	saved, err := repo.SaveBatch(context.Background(), "u1", "s1", items, KeepPerSpace)
	if err != nil {
		t.Fatalf("SaveBatch failed: %v", err)
	}
	if len(saved) != 2 || !saved[0].CreatedAt.Equal(now) {
		t.Fatalf("unexpected saved items: %+v", saved)
	}

	// 不归属该用户的空间在事务内锁行返回 ErrNotFound 并自动回滚。
	mock.ExpectBegin()
	mock.ExpectQuery(regexp.QuoteMeta("FOR UPDATE")).
		WithArgs("u2", "s1").
		WillReturnError(sql.ErrNoRows)
	mock.ExpectRollback()

	if _, err := repo.SaveBatch(context.Background(), "u2", "s1", items, KeepPerSpace); !errors.Is(err, ErrNotFound) {
		t.Fatalf("SaveBatch foreign space err = %v, want ErrNotFound", err)
	}

	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet SQL expectations: %v", err)
	}
}
