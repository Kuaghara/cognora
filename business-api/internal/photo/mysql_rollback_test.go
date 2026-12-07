package photo

import (
	"context"
	"encoding/json"
	"errors"
	"testing"
	"time"
)

func TestMySQLCompleteSolveRollsBackWhenRecordInsertFails(t *testing.T) {
	repository, mock := newPhotoMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	problem, session := testProblemAndSession(now)
	idempotency := testIdempotency(json.RawMessage(`{"mode":"SOLVE"}`), now)

	mock.ExpectBegin()
	expectActiveSpace(mock)
	expectPendingIdempotency(mock, idempotency)
	mock.ExpectExec("INSERT INTO problem_records").
		WillReturnError(errors.New("insert failed"))
	mock.ExpectRollback()

	err := repository.CompleteSolve(
		context.Background(), testUserPublic, testSpacePublic, problem, session, idempotency,
	)
	if err == nil {
		t.Fatal("CompleteSolve() error = nil")
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}
