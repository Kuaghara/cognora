package photo

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
)

const (
	testUserPublic  = "usr_actor"
	testSpacePublic = "00000000000000000000000004"
	testProblemID   = "00000000000000000000000001"
	testSessionID   = "00000000000000000000000002"
	testRequestHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
)

func TestMySQLClaimIdempotencyCreatesReservation(t *testing.T) {
	repository, mock := newPhotoMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	item := testIdempotency(nil, now)
	expectIdempotencyClaim(mock, now, nil)

	claim, err := repository.ClaimIdempotency(context.Background(), testUserPublic, item)
	if err != nil {
		t.Fatalf("ClaimIdempotency() error = %v", err)
	}
	if !claim.Acquired || claim.Record.Key != item.Key {
		t.Fatalf("claim = %#v", claim)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLClaimIdempotencyReplaysCompletedSnapshot(t *testing.T) {
	repository, mock := newPhotoMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	item := testIdempotency(nil, now)
	snapshot := json.RawMessage(`{"score":100}`)
	expectIdempotencyClaim(mock, now, snapshot)

	claim, err := repository.ClaimIdempotency(context.Background(), testUserPublic, item)
	if err != nil {
		t.Fatalf("ClaimIdempotency() error = %v", err)
	}
	if claim.Acquired || string(claim.Record.ResponseSnapshot) != string(snapshot) {
		t.Fatalf("claim = %#v", claim)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLClaimIdempotencyRejectsDifferentRequest(t *testing.T) {
	repository, mock := newPhotoMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	item := testIdempotency(nil, now)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT id FROM users[\\s\\S]+FOR UPDATE").
		WithArgs(testUserPublic).
		WillReturnRows(sqlmock.NewRows([]string{"id"}).AddRow(7))
	mock.ExpectQuery("SELECT[\\s\\S]+FROM idempotency_keys[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), item.Key).
		WillReturnRows(idempotencyRows(now, nil).AddRow(
			item.Key, item.Method, item.Path, strings.Repeat("b", 64), nil,
			now.Add(time.Hour), now, now,
		))
	mock.ExpectRollback()

	_, err := repository.ClaimIdempotency(context.Background(), testUserPublic, item)
	if !errors.Is(err, ErrIdempotencyConflict) {
		t.Fatalf("error = %v, want ErrIdempotencyConflict", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLCompleteSolveIsAtomic(t *testing.T) {
	repository, mock := newPhotoMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	problem, session := testProblemAndSession(now)
	idempotency := testIdempotency(json.RawMessage(`{"mode":"SOLVE"}`), now)
	tags := []byte(`["加法"]`)

	mock.ExpectBegin()
	expectActiveSpace(mock)
	expectPendingIdempotency(mock, idempotency)
	mock.ExpectExec("INSERT INTO problem_records").
		WithArgs(
			problem.PublicID, int64(7), int64(4), string(ModeSolve), session.PublicID,
			problem.RawQuestionText, problem.QuestionText, problem.AnswerText,
			string(CorrectionSourceServerHarness), 0.98, tags,
			string(ResultSourceServerAI), now, now,
		).
		WillReturnResult(sqlmock.NewResult(11, 1))
	mock.ExpectExec("INSERT INTO photo_judge_sessions").
		WithArgs(
			session.PublicID, int64(7), int64(4), int64(11), session.QuestionText,
			string(SessionSolved), session.ExpiresAt, now, now,
		).
		WillReturnResult(sqlmock.NewResult(12, 1))
	mock.ExpectExec("UPDATE idempotency_keys[\\s\\S]+response_snapshot").
		WithArgs([]byte(idempotency.ResponseSnapshot), now, int64(7), idempotency.Key, idempotency.RequestHash).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	if err := repository.CompleteSolve(
		context.Background(), testUserPublic, testSpacePublic, problem, session, idempotency,
	); err != nil {
		t.Fatalf("CompleteSolve() error = %v", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLBeginJudgeTransitionsSolvedToJudging(t *testing.T) {
	repository, mock := newPhotoMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	problem, session := testProblemAndSession(now)
	idempotency := testIdempotency(nil, now)

	mock.ExpectBegin()
	expectActiveSpace(mock)
	expectPendingIdempotency(mock, idempotency)
	expectJudgeSession(mock, session, int64(12), int64(11), SessionSolved)
	expectProblemRow(mock, problem)
	mock.ExpectExec("UPDATE photo_judge_sessions[\\s\\S]+SET status = \\?").
		WithArgs(string(SessionJudging), now, int64(7), int64(4), session.PublicID, string(SessionSolved)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	current, err := repository.BeginJudge(
		context.Background(), testUserPublic, testSpacePublic, session.PublicID, idempotency, now,
	)
	if err != nil {
		t.Fatalf("BeginJudge() error = %v", err)
	}
	if current.Problem.PublicID != problem.PublicID || current.Session.Status != SessionJudging {
		t.Fatalf("current = %#v", current)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLBeginJudgeExpiresSession(t *testing.T) {
	repository, mock := newPhotoMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	_, session := testProblemAndSession(now)
	expiredAt := now.Add(DefaultJudgeSessionTTL)
	idempotency := testIdempotency(nil, expiredAt)

	mock.ExpectBegin()
	expectActiveSpace(mock)
	expectPendingIdempotency(mock, idempotency)
	expectJudgeSession(mock, session, int64(12), int64(11), SessionSolved)
	mock.ExpectExec("UPDATE photo_judge_sessions[\\s\\S]+SET status = \\?").
		WithArgs(string(SessionExpired), expiredAt, int64(7), int64(4), session.PublicID).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	_, err := repository.BeginJudge(
		context.Background(), testUserPublic, testSpacePublic, session.PublicID, idempotency, expiredAt,
	)
	if !errors.Is(err, ErrJudgeSessionExpired) {
		t.Fatalf("error = %v, want ErrJudgeSessionExpired", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLCompleteJudgeUpdatesExistingProblemAndSession(t *testing.T) {
	repository, mock := newPhotoMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 5, 0, 0, time.UTC)
	problem, session := testProblemAndSession(now)
	judging := session
	judging.Status = SessionJudging
	completed := session
	completed.Status = SessionCompleted
	completed.UpdatedAt = now.Add(5 * time.Minute)
	isCorrect := true
	score := 100
	problem.Mode = ModeJudge
	problem.IsCorrect = &isCorrect
	problem.Score = &score
	problem.UpdatedAt = completed.UpdatedAt
	idempotency := testIdempotency(json.RawMessage(`{"mode":"JUDGE"}`), now)
	idempotency.UpdatedAt = completed.UpdatedAt
	tags := []byte(`["加法"]`)

	mock.ExpectBegin()
	expectActiveSpace(mock)
	expectPendingIdempotency(mock, idempotency)
	expectJudgeSession(mock, judging, int64(12), int64(11), SessionJudging)
	expectProblemRow(mock, ProblemRecord{
		PublicID: testProblemID, Mode: ModeSolve, JudgeSessionID: testSessionID,
		RawQuestionText: "求 1＋1", QuestionText: "求 1+1", AnswerText: "2",
		CorrectionSource: CorrectionSourceServerHarness, KnowledgeTags: []string{"加法"},
		ResultSource: ResultSourceServerAI, CreatedAt: now, UpdatedAt: now,
	})
	mock.ExpectExec("UPDATE problem_records[\\s\\S]+SET mode = \\?").
		WithArgs(
			string(ModeJudge), true, 100, tags, string(ResultSourceServerAI),
			completed.UpdatedAt, int64(7), int64(4), int64(11), string(ModeSolve),
		).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("UPDATE photo_judge_sessions[\\s\\S]+SET status = \\?").
		WithArgs(string(SessionCompleted), completed.UpdatedAt, int64(7), int64(4), int64(12), string(SessionJudging)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("UPDATE idempotency_keys[\\s\\S]+response_snapshot").
		WithArgs([]byte(idempotency.ResponseSnapshot), completed.UpdatedAt, int64(7), idempotency.Key, idempotency.RequestHash).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	if err := repository.CompleteJudge(
		context.Background(), testUserPublic, testSpacePublic, problem, completed, idempotency,
	); err != nil {
		t.Fatalf("CompleteJudge() error = %v", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLFailJudgeOnlyMarksJudgingSessionFailed(t *testing.T) {
	repository, mock := newPhotoMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 5, 0, 0, time.UTC)
	_, session := testProblemAndSession(now)
	session.Status = SessionJudging

	mock.ExpectBegin()
	expectActiveSpace(mock)
	expectJudgeSession(mock, session, int64(12), int64(11), SessionJudging)
	mock.ExpectExec("UPDATE photo_judge_sessions[\\s\\S]+SET status = \\?").
		WithArgs(string(SessionFailed), now, int64(7), int64(4), session.PublicID).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	if err := repository.FailJudge(
		context.Background(), testUserPublic, testSpacePublic, session.PublicID, now,
	); err != nil {
		t.Fatalf("FailJudge() error = %v", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLExpireJudgeSessionsUsesBoundedUpdate(t *testing.T) {
	repository, mock := newPhotoMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 30, 0, 0, time.UTC)
	mock.ExpectExec("UPDATE photo_judge_sessions[\\s\\S]+ORDER BY expires_at[\\s\\S]+LIMIT \\?").
		WithArgs(
			string(SessionExpired), now,
			string(SessionSolving), string(SessionSolved), string(SessionJudging),
			now, 25,
		).
		WillReturnResult(sqlmock.NewResult(0, 2))

	count, err := repository.ExpireJudgeSessions(context.Background(), now, 25)
	if err != nil {
		t.Fatalf("ExpireJudgeSessions() error = %v", err)
	}
	if count != 2 {
		t.Fatalf("count = %d", count)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func expectIdempotencyClaim(mock sqlmock.Sqlmock, now time.Time, snapshot json.RawMessage) {
	mock.ExpectBegin()
	mock.ExpectQuery("SELECT id FROM users[\\s\\S]+FOR UPDATE").
		WithArgs(testUserPublic).
		WillReturnRows(sqlmock.NewRows([]string{"id"}).AddRow(7))
	rows := idempotencyRows(now, snapshot)
	if snapshot == nil {
		rows = sqlmock.NewRows([]string{
			"key", "method", "path", "request_hash", "response_snapshot",
			"expires_at", "created_at", "updated_at",
		})
	}
	mock.ExpectQuery("SELECT[\\s\\S]+FROM idempotency_keys[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), "idem-solve").
		WillReturnRows(rows)
	if snapshot == nil {
		mock.ExpectExec("INSERT INTO idempotency_keys").
			WithArgs(
				int64(7), "idem-solve", solveMethod, solvePath, testRequestHash,
				now.Add(24*time.Hour), now, now,
			).
			WillReturnResult(sqlmock.NewResult(1, 1))
	}
	mock.ExpectCommit()
}

func idempotencyRows(now time.Time, snapshot json.RawMessage) *sqlmock.Rows {
	rows := sqlmock.NewRows([]string{
		"key", "method", "path", "request_hash", "response_snapshot",
		"expires_at", "created_at", "updated_at",
	})
	if snapshot != nil {
		rows.AddRow(
			"idem-solve", solveMethod, solvePath, testRequestHash, []byte(snapshot),
			now.Add(24*time.Hour), now, now,
		)
	}
	return rows
}

func expectActiveSpace(mock sqlmock.Sqlmock) {
	mock.ExpectQuery("SELECT u\\.id, s\\.id[\\s\\S]+FROM users AS u[\\s\\S]+FOR UPDATE").
		WithArgs(testUserPublic, testSpacePublic).
		WillReturnRows(sqlmock.NewRows([]string{"user_id", "space_id"}).AddRow(7, 4))
}

func expectPendingIdempotency(mock sqlmock.Sqlmock, item IdempotencyRecord) {
	mock.ExpectQuery("SELECT[\\s\\S]+FROM idempotency_keys[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), item.Key).
		WillReturnRows(sqlmock.NewRows([]string{
			"key", "method", "path", "request_hash", "response_snapshot",
			"expires_at", "created_at", "updated_at",
		}).AddRow(
			item.Key, item.Method, item.Path, item.RequestHash, nil,
			item.ExpiresAt, item.CreatedAt, item.UpdatedAt,
		))
}

func expectJudgeSession(
	mock sqlmock.Sqlmock,
	session JudgeSession,
	internalSessionID, internalProblemID int64,
	status SessionStatus,
) {
	mock.ExpectQuery("SELECT id, public_id, problem_record_id[\\s\\S]+FROM photo_judge_sessions[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), int64(4), session.PublicID).
		WillReturnRows(sqlmock.NewRows([]string{
			"id", "public_id", "problem_record_id", "question_text", "status",
			"expires_at", "created_at", "updated_at",
		}).AddRow(
			internalSessionID, session.PublicID, internalProblemID, session.QuestionText,
			string(status), session.ExpiresAt, session.CreatedAt, session.UpdatedAt,
		))
}

func expectProblemRow(mock sqlmock.Sqlmock, problem ProblemRecord) {
	var correction, isCorrect, score any
	if problem.CorrectionConfidence != nil {
		correction = *problem.CorrectionConfidence
	}
	if problem.IsCorrect != nil {
		if *problem.IsCorrect {
			isCorrect = 1
		} else {
			isCorrect = 0
		}
	}
	if problem.Score != nil {
		score = *problem.Score
	}
	tags, _ := json.Marshal(problem.KnowledgeTags)
	mock.ExpectQuery("SELECT[\\s\\S]+FROM problem_records AS p[\\s\\S]+FOR UPDATE").
		WithArgs(int64(7), int64(4), int64(11)).
		WillReturnRows(sqlmock.NewRows([]string{
			"public_id", "mode", "judge_session_id", "raw_question_text",
			"question_text", "answer_text", "correction_source",
			"correction_confidence", "is_correct", "score", "knowledge_tags_json",
			"result_source", "created_at", "updated_at",
		}).AddRow(
			problem.PublicID, string(problem.Mode), problem.JudgeSessionID,
			problem.RawQuestionText, problem.QuestionText, problem.AnswerText,
			string(problem.CorrectionSource), correction, isCorrect, score,
			[]byte(tags), string(problem.ResultSource), problem.CreatedAt, problem.UpdatedAt,
		))
}

func testProblemAndSession(now time.Time) (ProblemRecord, JudgeSession) {
	confidence := 0.98
	problem := ProblemRecord{
		PublicID:             testProblemID,
		UserID:               testUserPublic,
		SpaceID:              testSpacePublic,
		Mode:                 ModeSolve,
		JudgeSessionID:       testSessionID,
		RawQuestionText:      "求 1＋1",
		QuestionText:         "求 1+1",
		AnswerText:           "2",
		CorrectionSource:     CorrectionSourceServerHarness,
		CorrectionConfidence: &confidence,
		KnowledgeTags:        []string{"加法"},
		ResultSource:         ResultSourceServerAI,
		CreatedAt:            now,
		UpdatedAt:            now,
	}
	session := JudgeSession{
		PublicID:        testSessionID,
		UserID:          testUserPublic,
		SpaceID:         testSpacePublic,
		ProblemRecordID: testProblemID,
		QuestionText:    problem.QuestionText,
		Status:          SessionSolved,
		ExpiresAt:       now.Add(DefaultJudgeSessionTTL),
		CreatedAt:       now,
		UpdatedAt:       now,
	}
	return problem, session
}

func testIdempotency(snapshot json.RawMessage, now time.Time) IdempotencyRecord {
	return IdempotencyRecord{
		Key:              "idem-solve",
		Method:           solveMethod,
		Path:             solvePath,
		RequestHash:      testRequestHash,
		ResponseSnapshot: snapshot,
		ExpiresAt:        now.Add(DefaultIdempotencyTTL),
		CreatedAt:        now,
		UpdatedAt:        now,
	}
}

func newPhotoMySQLMock(t *testing.T) (*MySQLRepository, sqlmock.Sqlmock) {
	t.Helper()
	db, mock, err := sqlmock.New(sqlmock.QueryMatcherOption(sqlmock.QueryMatcherRegexp))
	if err != nil {
		t.Fatalf("sqlmock.New() error = %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	repository, err := NewMySQLRepository(db)
	if err != nil {
		t.Fatalf("NewMySQLRepository() error = %v", err)
	}
	return repository, mock
}
