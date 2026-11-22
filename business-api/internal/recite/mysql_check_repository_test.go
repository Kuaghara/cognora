package recite

import (
	"context"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
)

var checkSessionLockColumns = []string{
	"id",
	"user_id",
	"space_id",
	"article_id",
	"public_id",
	"status",
	"article_title",
	"target_text",
	"started_at",
	"expires_at",
	"finish_started_at",
	"article_public_id",
}

var checkResultColumns = []string{
	"article_title",
	"target_text",
	"asr_text",
	"normalized_asr_text",
	"asr_confidence",
	"accuracy",
	"missing_words_json",
	"wrong_words_json",
	"low_confidence_words_json",
	"suggestion",
	"low_accuracy",
	"comparison_version",
	"suggestion_source",
	"finished_at",
}

func checkSessionLockRows(
	now time.Time,
	status CheckStatus,
) *sqlmock.Rows {
	return sqlmock.NewRows(checkSessionLockColumns).AddRow(
		41,
		7,
		4,
		11,
		testSessionID,
		string(status),
		"岳阳楼记",
		"先天下之忧而忧",
		now,
		now.Add(30*time.Minute),
		nil,
		testArticleID,
	)
}

func TestMySQLRepositoryCreateCheckSessionSnapshotsArticle(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	expiresAt := now.Add(30 * time.Minute)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u\\.id, s\\.id, a\\.id, a\\.title, a\\.content[\\s\\S]+FOR UPDATE").
		WithArgs(testActor, testSpace, testArticleID).
		WillReturnRows(sqlmock.NewRows([]string{
			"user_id", "space_id", "article_id", "title", "content",
		}).AddRow(7, 4, 11, "岳阳楼记", "先天下之忧而忧"))
	mock.ExpectExec("INSERT INTO recite_check_sessions").
		WithArgs(
			testSessionID, int64(7), int64(4), int64(11), "岳阳楼记",
			"先天下之忧而忧", now, expiresAt, now, now,
		).
		WillReturnResult(sqlmock.NewResult(41, 1))
	mock.ExpectCommit()

	session, err := repository.CreateCheckSession(
		context.Background(),
		testActor,
		testSpace,
		testArticleID,
		testSessionID,
		now,
		expiresAt,
	)
	if err != nil {
		t.Fatalf("CreateCheckSession() error = %v", err)
	}
	if session.SessionID != testSessionID ||
		session.ArticlePublicID != testArticleID ||
		session.TargetText != "先天下之忧而忧" {
		t.Fatalf("session = %#v", session)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositorySaveCheckTranscriptInActiveSession(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 1, 0, 0, time.UTC)
	result := ASRResult{
		Text:               "先天下之忧而优",
		Confidence:         0.93,
		LowConfidenceWords: []string{"优"},
	}

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT cs\\.id, cs\\.user_id[\\s\\S]+FOR UPDATE").
		WithArgs(testActor, testSpace, testSessionID).
		WillReturnRows(checkSessionLockRows(now, CheckStatusActive))
	mock.ExpectExec("INSERT INTO recite_check_transcripts[\\s\\S]+ON DUPLICATE KEY UPDATE").
		WithArgs(41, result.Text, result.Confidence, sqlmock.AnyArg(), now, now).
		WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectCommit()

	if err := repository.SaveCheckTranscript(
		context.Background(),
		testActor,
		testSpace,
		testSessionID,
		result,
		now,
	); err != nil {
		t.Fatalf("SaveCheckTranscript() error = %v", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryBeginCheckFinishClaimsActiveSession(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 2, 0, 0, time.UTC)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT cs\\.id, cs\\.user_id[\\s\\S]+FOR UPDATE").
		WithArgs(testActor, testSpace, testSessionID).
		WillReturnRows(checkSessionLockRows(now, CheckStatusActive))
	mock.ExpectExec("UPDATE recite_check_sessions[\\s\\S]+SET status = 'FINISHING'").
		WithArgs(now, now, int64(41)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectQuery("SELECT asr_text, asr_confidence, low_confidence_words_json").
		WithArgs(int64(41)).
		WillReturnRows(sqlmock.NewRows([]string{
			"asr_text", "asr_confidence", "low_confidence_words_json",
		}).AddRow("先天下之忧而忧", 0.99, []byte("[]")))
	mock.ExpectCommit()

	stored, err := repository.BeginCheckFinish(
		context.Background(),
		testActor,
		testSpace,
		testSessionID,
		now,
	)
	if err != nil {
		t.Fatalf("BeginCheckFinish() error = %v", err)
	}
	if stored.Status != CheckStatusFinishing ||
		stored.Transcript == nil ||
		stored.Transcript.Text != "先天下之忧而忧" {
		t.Fatalf("stored = %#v", stored)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryCompleteCheckPersistsUnconfirmedResult(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 3, 0, 0, time.UTC)
	result := CheckResult{
		SessionID:          testSessionID,
		ArticlePublicID:    testArticleID,
		ArticleTitle:       "岳阳楼记",
		TargetText:         "先天下之忧而忧",
		ASRText:            "先天下之忧而优",
		NormalizedASRText:  "先天下之忧而优",
		ASRConfidence:      0.93,
		Accuracy:           90,
		MissingWords:       []string{},
		WrongWords:         []string{"忧→优"},
		LowConfidenceWords: []string{},
		Suggestion:         "注意易错字。",
		LowAccuracy:        false,
		ComparisonVersion:  ComparisonVersion,
		SuggestionSource:   SuggestionHybrid,
		FinishedAt:         now,
	}

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT cs\\.id, cs\\.user_id[\\s\\S]+FOR UPDATE").
		WithArgs(testActor, testSpace, testSessionID).
		WillReturnRows(checkSessionLockRows(now, CheckStatusFinishing))
	mock.ExpectExec("INSERT INTO recite_check_results").
		WithArgs(
			int64(41), result.ArticleTitle, result.TargetText, result.ASRText,
			result.NormalizedASRText, result.ASRConfidence, result.Accuracy,
			sqlmock.AnyArg(), sqlmock.AnyArg(), sqlmock.AnyArg(),
			result.Suggestion, result.LowAccuracy, result.ComparisonVersion,
			string(result.SuggestionSource), result.FinishedAt,
		).
		WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectExec("UPDATE recite_check_sessions[\\s\\S]+SET status = 'FINISHED'").
		WithArgs(result.FinishedAt, result.FinishedAt, int64(41)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	stored, err := repository.CompleteCheck(context.Background(), testActor, testSpace, result)
	if err != nil {
		t.Fatalf("CompleteCheck() error = %v", err)
	}
	if stored.SessionID != testSessionID || stored.Accuracy != 90 {
		t.Fatalf("stored = %#v", stored)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryConfirmCheckCommitsRecordAndState(t *testing.T) {
	repository, mock := newReciteMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 4, 0, 0, time.UTC)
	record := testRecord(now)
	result := CheckResult{
		SessionID:          record.SessionID,
		ArticlePublicID:    record.ArticlePublicID,
		ArticleTitle:       record.ArticleTitle,
		TargetText:         record.TargetText,
		ASRText:            record.ASRText,
		NormalizedASRText:  record.NormalizedASRText,
		ASRConfidence:      *record.ASRConfidence,
		Accuracy:           record.Accuracy,
		MissingWords:       record.MissingWords,
		WrongWords:         record.WrongWords,
		LowConfidenceWords: record.LowConfidenceWords,
		Suggestion:         record.Suggestion,
		LowAccuracy:        record.LowAccuracy,
		ComparisonVersion:  record.ComparisonVersion,
		SuggestionSource:   record.SuggestionSource,
		FinishedAt:         now,
	}

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT cs\\.id, cs\\.user_id[\\s\\S]+FOR UPDATE").
		WithArgs(testActor, testSpace, testSessionID).
		WillReturnRows(checkSessionLockRows(now, CheckStatusFinished))
	mock.ExpectQuery("SELECT article_title, target_text[\\s\\S]+FROM recite_check_results").
		WithArgs(int64(41)).
		WillReturnRows(sqlmock.NewRows(checkResultColumns).AddRow(
			result.ArticleTitle,
			result.TargetText,
			result.ASRText,
			result.NormalizedASRText,
			result.ASRConfidence,
			result.Accuracy,
			[]byte("[]"),
			[]byte(`["忧→优"]`),
			[]byte("[]"),
			result.Suggestion,
			result.LowAccuracy,
			result.ComparisonVersion,
			string(result.SuggestionSource),
			result.FinishedAt,
		))
	mock.ExpectQuery("SELECT[\\s\\S]+FROM recite_records AS r[\\s\\S]+r\\.idempotency_key_hash = \\?[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), int64(4), record.IdempotencyKeyHash).
		WillReturnRows(sqlmock.NewRows(recordColumns))
	mock.ExpectExec("INSERT INTO recite_records").
		WithArgs(
			record.PublicID, int64(7), int64(4), int64(11), record.SessionID,
			record.IdempotencyKeyHash, record.RequestHash, record.ArticleTitle,
			record.TargetText, record.ASRText, record.NormalizedASRText,
			*record.ASRConfidence, record.Accuracy,
			sqlmock.AnyArg(), sqlmock.AnyArg(), sqlmock.AnyArg(),
			record.Suggestion, record.LowAccuracy, record.ComparisonVersion,
			string(record.SuggestionSource), record.CreatedAt,
		).
		WillReturnResult(sqlmock.NewResult(12, 1))
	mock.ExpectExec("UPDATE recite_check_sessions[\\s\\S]+SET status = 'CONFIRMED'").
		WithArgs(now, now, int64(41)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	stored, existed, err := repository.ConfirmCheck(
		context.Background(),
		testActor,
		testSpace,
		testSessionID,
		record.IdempotencyKeyHash,
		record.RequestHash,
		record,
		now,
	)
	if err != nil {
		t.Fatalf("ConfirmCheck() error = %v", err)
	}
	if existed || stored.PublicID != record.PublicID {
		t.Fatalf("stored = %#v, existed = %v", stored, existed)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}
