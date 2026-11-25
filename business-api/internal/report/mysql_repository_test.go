package report

import (
	"context"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
)

func TestMySQLRepositoryAggregateWeeklyDailyAndReciteAccuracy(t *testing.T) {
	db, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New() error = %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })

	repo, err := NewMySQLRepository(db)
	if err != nil {
		t.Fatalf("NewMySQLRepository() error = %v", err)
	}

	start := time.Date(2026, 11, 19, 0, 0, 0, 0, time.UTC)
	end := time.Date(2026, 11, 25, 23, 59, 59, 999999999, time.UTC)

	mock.ExpectQuery("SELECT s\\.public_id[\\s\\S]+FROM learning_spaces s").
		WithArgs("usr_actor").
		WillReturnRows(sqlmock.NewRows([]string{"public_id"}).AddRow("spc_math"))

	mock.ExpectQuery("SELECT DATE_FORMAT\\(p\\.created_at, '%Y-%m-%d'\\)[\\s\\S]+FROM problem_records p").
		WithArgs("usr_actor", "spc_math", start, end.Add(time.Nanosecond)).
		WillReturnRows(
			sqlmock.NewRows([]string{"day", "count", "correct"}).
				AddRow("2026-11-25T00:00:00Z", 2, 1),
		)

	mock.ExpectQuery("SELECT DATE_FORMAT\\(rec\\.created_at, '%Y-%m-%d'\\), COUNT\\(\\*\\), COALESCE\\(SUM\\(rec\\.accuracy\\), 0\\)").
		WithArgs("usr_actor", "spc_math", start, end.Add(time.Nanosecond)).
		WillReturnRows(sqlmock.NewRows([]string{"day", "count", "acc_sum"}))

	mock.ExpectQuery("SELECT p\\.is_correct, p\\.knowledge_tags_json[\\s\\S]+FROM problem_records p").
		WithArgs("usr_actor", "spc_math", start, end.Add(time.Nanosecond)).
		WillReturnRows(sqlmock.NewRows([]string{"is_correct", "knowledge_tags_json"}))

	weekly, err := repo.AggregateWeekly(context.Background(), "usr_actor", start, end)
	if err != nil {
		t.Fatalf("AggregateWeekly() error = %v", err)
	}
	if weekly.ProblemCount != 2 || weekly.CorrectCount != 1 {
		t.Fatalf("problem counts = %d/%d, want 2/1", weekly.ProblemCount, weekly.CorrectCount)
	}
	if weekly.ReciteCount != 0 || weekly.AverageAccuracy != 0 {
		t.Fatalf("recite stats = %d / %.2f, want 0 / 0", weekly.ReciteCount, weekly.AverageAccuracy)
	}
	if len(weekly.Daily) != 7 {
		t.Fatalf("len(Daily) = %d, want 7", len(weekly.Daily))
	}
	last := weekly.Daily[6]
	if last.Date != "2026-11-25" || last.ProblemCount != 2 || last.CorrectCount != 1 {
		t.Fatalf("last daily stat = %+v, want 2026-11-25 with 2 problems / 1 correct", last)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}
