package recite

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
)

const (
	testActor     = "usr_actor"
	testSpace     = "spc_primary"
	testArticleID = "AAAAAAAAAAAAAAAAAAAAAAAAAA"
	testSessionID = "BBBBBBBBBBBBBBBBBBBBBBBBBB"
	testRecordID  = "CCCCCCCCCCCCCCCCCCCCCCCCCC"
)

var articleColumns = []string{
	"public_id", "user_public_id", "space_public_id", "title", "content",
	"source_type", "source_material_id", "source_section_id", "is_builtin",
	"is_deleted", "created_at", "updated_at",
}

var recordColumns = []string{
	"public_id", "user_public_id", "space_public_id", "article_public_id",
	"check_session_id", "idempotency_key_hash", "request_hash", "article_title",
	"target_text", "asr_text", "normalized_asr_text", "asr_confidence", "accuracy",
	"missing_words_json", "wrong_words_json", "low_confidence_words_json",
	"suggestion", "low_accuracy", "comparison_version", "suggestion_source",
	"created_at",
}

func newReciteMySQLMock(t *testing.T) (*MySQLRepository, sqlmock.Sqlmock) {
	t.Helper()
	db, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = db.Close() })
	repository, err := NewMySQLRepository(db)
	if err != nil {
		t.Fatal(err)
	}
	return repository, mock
}

func testArticle(now time.Time) Article {
	return Article{
		PublicID:   testArticleID,
		UserID:     testActor,
		SpaceID:    testSpace,
		Title:      "岳阳楼记",
		Content:    "先天下之忧而忧",
		SourceType: SourceManual,
		CreatedAt:  now,
		UpdatedAt:  now,
	}
}

func testRecord(now time.Time) Record {
	confidence := 0.93
	return Record{
		PublicID:           testRecordID,
		UserID:             testActor,
		SpaceID:            testSpace,
		ArticlePublicID:    testArticleID,
		SessionID:          testSessionID,
		IdempotencyKeyHash: strings64('a'),
		RequestHash:        strings64('b'),
		ArticleTitle:       "岳阳楼记",
		TargetText:         "先天下之忧而忧",
		ASRText:            "先天下之忧而优",
		NormalizedASRText:  "先天下之忧而优",
		ASRConfidence:      &confidence,
		Accuracy:           90,
		MissingWords:       []string{},
		WrongWords:         []string{"忧→优"},
		LowConfidenceWords: []string{},
		Suggestion:         "注意易错字。",
		LowAccuracy:        false,
		ComparisonVersion:  ComparisonVersion,
		SuggestionSource:   SuggestionHybrid,
		CreatedAt:          now,
	}
}

func strings64(value byte) string {
	result := make([]byte, 64)
	for index := range result {
		result[index] = value
	}
	return string(result)
}

func TestMySQLRepositoryResolveActiveSpaceAndListArticles(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	mock.ExpectQuery("SELECT s\\.public_id[\\s\\S]+FROM users AS u").WithArgs(testActor).
		WillReturnRows(sqlmock.NewRows([]string{"public_id"}).AddRow(testSpace))
	mock.ExpectQuery("SELECT[\\s\\S]+FROM recite_articles AS a[\\s\\S]+LIMIT \\? OFFSET \\?").
		WithArgs(testActor, testSpace, 51, 0).
		WillReturnRows(sqlmock.NewRows(articleColumns).
			AddRow(testArticleID, testActor, testSpace, "岳阳楼记", "正文", "MANUAL", nil, nil, false, false, now, now))

	spaceID, err := repository.ResolveActiveSpaceID(context.Background(), testActor)
	if err != nil || spaceID != testSpace {
		t.Fatalf("spaceID = %q, error = %v", spaceID, err)
	}
	items, err := repository.ListArticles(context.Background(), testActor, testSpace, 0, 51)
	if err != nil {
		t.Fatal(err)
	}
	if len(items) != 1 || items[0].SourceType != SourceManual || items[0].SourceMaterialID != "" {
		t.Fatalf("items = %#v", items)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryGetArticleHidesCrossSpace(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	mock.ExpectQuery("SELECT[\\s\\S]+FROM recite_articles AS a[\\s\\S]+a\\.public_id = \\?").
		WithArgs(testActor, "spc_other", testArticleID).
		WillReturnRows(sqlmock.NewRows(articleColumns))

	_, err := repository.GetArticle(context.Background(), testActor, "spc_other", testArticleID)
	if !errors.Is(err, ErrArticleNotFound) {
		t.Fatalf("error = %v, want ErrArticleNotFound", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryCreateArticleIsAtomic(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	article := testArticle(now)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u\\.id, s\\.id[\\s\\S]+FOR UPDATE").
		WithArgs(testActor, testSpace).
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(7, 4))
	mock.ExpectExec("INSERT INTO recite_articles").
		WithArgs(
			article.PublicID, int64(7), int64(4), article.Title, article.Content,
			string(article.SourceType), "", "", false, article.CreatedAt, article.UpdatedAt,
		).
		WillReturnResult(sqlmock.NewResult(11, 1))
	mock.ExpectCommit()

	stored, err := repository.CreateArticle(context.Background(), testActor, testSpace, article)
	if err != nil {
		t.Fatal(err)
	}
	if stored.PublicID != article.PublicID {
		t.Fatalf("stored = %#v", stored)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryUpdateAndSoftDeleteArticle(t *testing.T) {
	t.Run("update", func(t *testing.T) {
		repository, mock := newReciteMySQLMock(t)
		now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
		article := testArticle(now)
		article.Title = "更新标题"
		mock.ExpectBegin()
		mock.ExpectQuery("SELECT u\\.id, s\\.id, a\\.id[\\s\\S]+FOR UPDATE").
			WithArgs(testActor, testSpace, testArticleID).
			WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id", "article_id"}).AddRow(7, 4, 11))
		mock.ExpectExec("UPDATE recite_articles[\\s\\S]+SET title = \\?").
			WithArgs(article.Title, article.Content, article.UpdatedAt, int64(7), int64(4), int64(11)).
			WillReturnResult(sqlmock.NewResult(0, 1))
		mock.ExpectCommit()

		if _, err := repository.UpdateArticle(context.Background(), testActor, testSpace, article); err != nil {
			t.Fatal(err)
		}
		if err := mock.ExpectationsWereMet(); err != nil {
			t.Fatal(err)
		}
	})

	t.Run("delete", func(t *testing.T) {
		repository, mock := newReciteMySQLMock(t)
		deletedAt := time.Date(2026, 11, 21, 11, 0, 0, 0, time.UTC)
		mock.ExpectBegin()
		mock.ExpectQuery("SELECT u\\.id, s\\.id, a\\.id[\\s\\S]+FOR UPDATE").
			WithArgs(testActor, testSpace, testArticleID).
			WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id", "article_id"}).AddRow(7, 4, 11))
		mock.ExpectExec("UPDATE recite_articles[\\s\\S]+SET is_deleted = 1").
			WithArgs(deletedAt, deletedAt, int64(7), int64(4), int64(11)).
			WillReturnResult(sqlmock.NewResult(0, 1))
		mock.ExpectCommit()

		if err := repository.SoftDeleteArticle(context.Background(), testActor, testSpace, testArticleID, deletedAt); err != nil {
			t.Fatal(err)
		}
		if err := mock.ExpectationsWereMet(); err != nil {
			t.Fatal(err)
		}
	})
}

func TestMySQLRepositoryCreateRecordIdempotent(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	record := testRecord(now)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u\\.id, s\\.id[\\s\\S]+FOR UPDATE").
		WithArgs(testActor, testSpace).
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(7, 4))
	mock.ExpectQuery("SELECT[\\s\\S]+FROM recite_records AS r[\\s\\S]+r\\.idempotency_key_hash = \\?[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), int64(4), record.IdempotencyKeyHash).
		WillReturnRows(sqlmock.NewRows(recordColumns))
	mock.ExpectQuery("SELECT u\\.id, a\\.id[\\s\\S]+FOR UPDATE").
		WithArgs(testActor, testSpace, testArticleID).
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "article_id"}).AddRow(7, 11))
	mock.ExpectExec("INSERT INTO recite_records").
		WithArgs(
			record.PublicID, int64(7), int64(4), int64(11), record.SessionID,
			record.IdempotencyKeyHash, record.RequestHash, record.ArticleTitle,
			record.TargetText, record.ASRText, record.NormalizedASRText, 0.93,
			record.Accuracy, sqlmock.AnyArg(), sqlmock.AnyArg(), sqlmock.AnyArg(),
			record.Suggestion, record.LowAccuracy, record.ComparisonVersion,
			string(record.SuggestionSource), record.CreatedAt,
		).
		WillReturnResult(sqlmock.NewResult(12, 1))
	mock.ExpectCommit()

	stored, existed, err := repository.CreateRecordIdempotent(
		context.Background(), testActor, testSpace, record,
	)
	if err != nil {
		t.Fatalf("CreateRecordIdempotent() error = %v", err)
	}
	if existed || stored.PublicID != record.PublicID {
		t.Fatalf("stored = %#v, existed = %v", stored, existed)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryRecordIdempotencyReplaysSameRequest(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	record := testRecord(now)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u\\.id, s\\.id[\\s\\S]+FOR UPDATE").
		WithArgs(testActor, testSpace).
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(7, 4))
	mock.ExpectQuery("SELECT[\\s\\S]+FROM recite_records AS r[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), int64(4), record.IdempotencyKeyHash).
		WillReturnRows(sqlmock.NewRows(recordColumns).AddRow(
			record.PublicID, testActor, testSpace, testArticleID, testSessionID,
			record.IdempotencyKeyHash, record.RequestHash, record.ArticleTitle,
			record.TargetText, record.ASRText, record.NormalizedASRText, 0.93,
			record.Accuracy, []byte("[]"), []byte(`["忧→优"]`), []byte("[]"),
			record.Suggestion, false, record.ComparisonVersion,
			string(record.SuggestionSource), record.CreatedAt,
		))
	mock.ExpectRollback()

	stored, existed, err := repository.CreateRecordIdempotent(
		context.Background(), testActor, testSpace, record,
	)
	if err != nil {
		t.Fatal(err)
	}
	if !existed || stored.PublicID != record.PublicID {
		t.Fatalf("stored = %#v, existed = %v", stored, existed)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryRejectsIdempotencyRequestMismatch(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	record := testRecord(now)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u\\.id, s\\.id[\\s\\S]+FOR UPDATE").
		WithArgs(testActor, testSpace).
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(7, 4))
	mock.ExpectQuery("SELECT[\\s\\S]+FROM recite_records AS r[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), int64(4), record.IdempotencyKeyHash).
		WillReturnRows(sqlmock.NewRows(recordColumns).AddRow(
			record.PublicID, testActor, testSpace, testArticleID, testSessionID,
			record.IdempotencyKeyHash, strings64('f'), record.ArticleTitle,
			record.TargetText, record.ASRText, record.NormalizedASRText, 0.93,
			record.Accuracy, []byte("[]"), []byte("[]"), []byte("[]"),
			record.Suggestion, false, record.ComparisonVersion,
			string(record.SuggestionSource), record.CreatedAt,
		))
	mock.ExpectRollback()

	_, _, err := repository.CreateRecordIdempotent(context.Background(), testActor, testSpace, record)
	if !errors.Is(err, ErrIdempotencyConflict) {
		t.Fatalf("error = %v, want ErrIdempotencyConflict", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}
