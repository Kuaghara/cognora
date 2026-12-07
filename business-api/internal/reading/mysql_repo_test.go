package reading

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

func newMockReadingRepo(t *testing.T) (*MySQLRepo, sqlmock.Sqlmock, func()) {
	t.Helper()
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New failed: %v", err)
	}
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	repo, err := NewMySQLRepo(database.New(sqlx.NewDb(rawDB, "mysql")), clk)
	if err != nil {
		_ = rawDB.Close()
		t.Fatalf("NewMySQLRepo failed: %v", err)
	}
	return repo, mock, func() { _ = rawDB.Close() }
}

func TestMySQLRepoListSectionsAndProgress(t *testing.T) {
	repo, mock, cleanup := newMockReadingRepo(t)
	defer cleanup()

	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	matCols := []string{
		"id", "public_id", "title", "summary", "source_type",
		"parse_status", "version", "progress_percent", "updated_at",
	}

	// ListPage
	mock.ExpectQuery(regexp.QuoteMeta("SELECT COUNT(m.id)")).
		WithArgs("u1", "s1").
		WillReturnRows(sqlmock.NewRows([]string{"cnt"}).AddRow(int64(1)))
	mock.ExpectQuery(regexp.QuoteMeta("ORDER BY m.updated_at DESC, m.id DESC")).
		WithArgs("u1", "s1", 20, 0).
		WillReturnRows(sqlmock.NewRows(matCols).AddRow(
			uint64(10), "01J00000000000000000000001", "学习指南", "摘要",
			"OFFICIAL", "READY", 1, 50.0, now,
		))

	page, err := repo.ListPage(context.Background(), "u1", "s1", 1, 20)
	if err != nil || len(page.Items) != 1 || page.Total != 1 || page.HasNext {
		t.Fatalf("ListPage = %+v, err=%v", page, err)
	}

	// GetSections
	mock.ExpectQuery(regexp.QuoteMeta("FROM reading_materials m")).
		WithArgs("u1", "s1", "01J00000000000000000000001").
		WillReturnRows(sqlmock.NewRows(matCols).AddRow(
			uint64(10), "01J00000000000000000000001", "学习指南", "摘要",
			"OFFICIAL", "READY", 1, 50.0, now,
		))
	mock.ExpectQuery(regexp.QuoteMeta("ORDER BY section_index ASC, id ASC")).
		WithArgs(uint64(10), MaxSectionsPerMat).
		WillReturnRows(sqlmock.NewRows([]string{"public_id", "section_index", "page_no", "title", "text", "anchor"}).
			AddRow("01J00000000000000000000010", 0, 1, "第一节", "正文一", "sec_001:p1:0-3"))

	mat, secs, prog, err := repo.GetSections(context.Background(), "u1", "s1", "01J00000000000000000000001")
	if err != nil || mat.Title != "学习指南" || len(secs) != 1 || prog != 50.0 {
		t.Fatalf("GetSections = %+v, %+v, %v, err=%v", mat, secs, prog, err)
	}

	// GetProgress (尚未保存进度时返回 0% 默认对象)
	mock.ExpectQuery(regexp.QuoteMeta("FROM reading_materials m")).
		WithArgs("u1", "s1", "01J00000000000000000000001").
		WillReturnRows(sqlmock.NewRows(matCols).AddRow(
			uint64(10), "01J00000000000000000000001", "学习指南", "摘要",
			"OFFICIAL", "READY", 1, 0.0, now,
		))
	mock.ExpectQuery(regexp.QuoteMeta("FROM reading_progress pr")).
		WithArgs("u1", uint64(10)).
		WillReturnError(sql.ErrNoRows)

	gotProg, err := repo.GetProgress(context.Background(), "u1", "s1", "01J00000000000000000000001")
	if err != nil || gotProg.Percent != 0 || gotProg.MaterialID != "01J00000000000000000000001" {
		t.Fatalf("GetProgress = %+v, err=%v", gotProg, err)
	}

	// SaveProgress (事务 upsert)
	mock.ExpectBegin()
	mock.ExpectQuery(regexp.QuoteMeta("FOR UPDATE")).
		WithArgs("u1", "s1", "01J00000000000000000000001", "01J00000000000000000000010").
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "material_id", "section_id"}).
			AddRow(uint64(1), uint64(10), uint64(100)))
	mock.ExpectExec(regexp.QuoteMeta("INSERT INTO reading_progress")).
		WithArgs(uint64(1), uint64(10), uint64(100), "sec_001:p1:0-3", 75.0, now).
		WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectQuery(regexp.QuoteMeta("FROM reading_materials m")).
		WithArgs("u1", "s1", "01J00000000000000000000001").
		WillReturnRows(sqlmock.NewRows(matCols).AddRow(
			uint64(10), "01J00000000000000000000001", "学习指南", "摘要",
			"OFFICIAL", "READY", 1, 75.0, now,
		))
	mock.ExpectCommit()

	saved, err := repo.SaveProgress(context.Background(), "u1", "s1", "01J00000000000000000000001", secs[0], 75.0)
	if err != nil || saved.ProgressPercent != 75.0 {
		t.Fatalf("SaveProgress = %+v, err=%v", saved, err)
	}

	// 跨用户读取返回 ErrMaterialNotFound
	mock.ExpectQuery(regexp.QuoteMeta("FROM reading_materials m")).
		WithArgs("u2", "s1", "01J00000000000000000000001").
		WillReturnError(sql.ErrNoRows)
	_, err = repo.GetMaterial(context.Background(), "u2", "s1", "01J00000000000000000000001")
	if !errors.Is(err, ErrMaterialNotFound) {
		t.Fatalf("foreign GetMaterial err = %v, want ErrMaterialNotFound", err)
	}

	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet SQL expectations: %v", err)
	}
}

func TestMySQLRepoSyncCuratedSeedsAndSplits(t *testing.T) {
	repo, mock, cleanup := newMockReadingRepo(t)
	defer cleanup()

	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)

	mock.ExpectBegin()
	mock.ExpectQuery(regexp.QuoteMeta("FOR UPDATE")).
		WithArgs("u1", "s1").
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(uint64(1), uint64(2)))
	mock.ExpectQuery(regexp.QuoteMeta("FROM space_curated_content")).
		WithArgs(uint64(2), maxCuratedSync).
		WillReturnRows(sqlmock.NewRows([]string{"id", "title", "summary", "content", "updated_at"}).
			AddRow(uint64(7), "高频考点", "重点摘要", "第一段正文。\n\n第二段正文。", now))
	mock.ExpectQuery(regexp.QuoteMeta("FROM reading_materials")).
		WithArgs(uint64(1), uint64(2), "curated:7").
		WillReturnError(sql.ErrNoRows)
	mock.ExpectExec(regexp.QuoteMeta("INSERT INTO reading_materials")).
		WillReturnResult(sqlmock.NewResult(55, 1))
	mock.ExpectExec(regexp.QuoteMeta("INSERT INTO reading_sections")).
		WillReturnResult(sqlmock.NewResult(1, 2))
	mock.ExpectCommit()

	if err := repo.SyncCurated(context.Background(), "u1", "s1"); err != nil {
		t.Fatalf("SyncCurated failed: %v", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet SQL expectations: %v", err)
	}
}
