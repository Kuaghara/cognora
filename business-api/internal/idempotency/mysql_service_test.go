package idempotency

import (
	"context"
	"database/sql"
	"errors"
	"regexp"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
)

func TestMySQLServiceClaimsNewRequest(t *testing.T) {
	db, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	mock.ExpectBegin()
	mock.ExpectQuery(regexp.QuoteMeta(
		`SELECT id FROM users WHERE public_id=? AND is_deleted=0`,
	)).WithArgs("usr_owner").WillReturnRows(
		sqlmock.NewRows([]string{"id"}).AddRow(uint64(7)),
	)
	mock.ExpectQuery("SELECT method,path,request_hash,response_snapshot,expires_at").
		WithArgs(uint64(7), "key-1").
		WillReturnError(sql.ErrNoRows)
	mock.ExpectExec("INSERT INTO idempotency_keys").
		WithArgs(uint64(7), "key-1", "POST", "/api/spaces", "hash", sqlmock.AnyArg()).
		WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectCommit()

	service, _ := NewMySQLService(db)
	claim, err := service.Claim(
		context.Background(),
		"usr_owner",
		"key-1",
		"POST",
		"/api/spaces",
		"hash",
		time.Minute,
	)
	if err != nil {
		t.Fatalf("Claim() error = %v", err)
	}
	if !claim.Acquired || claim.Snapshot != nil {
		t.Fatalf("Claim() = %+v", claim)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLServiceReplaysCompletedSnapshotAndRejectsHashConflict(t *testing.T) {
	expiresAt := time.Now().UTC().Add(time.Hour)
	snapshot := `{"status":201,"headers":{"Content-Type":"application/json"},"body":"eyJjb2RlIjowfQ=="}`
	tests := []struct {
		name        string
		requestHash string
		wantErr     error
		wantReplay  bool
	}{
		{name: "replay", requestHash: "hash", wantReplay: true},
		{name: "different request", requestHash: "other", wantErr: ErrConflict},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			db, mock, err := sqlmock.New()
			if err != nil {
				t.Fatal(err)
			}
			defer db.Close()
			mock.ExpectBegin()
			mock.ExpectQuery(regexp.QuoteMeta(
				`SELECT id FROM users WHERE public_id=? AND is_deleted=0`,
			)).WithArgs("usr_owner").WillReturnRows(
				sqlmock.NewRows([]string{"id"}).AddRow(uint64(7)),
			)
			mock.ExpectQuery("SELECT method,path,request_hash,response_snapshot,expires_at").
				WithArgs(uint64(7), "key-1").
				WillReturnRows(
					sqlmock.NewRows([]string{
						"method",
						"path",
						"request_hash",
						"response_snapshot",
						"expires_at",
					}).AddRow(
						"POST",
						"/api/spaces",
						"hash",
						[]byte(snapshot),
						expiresAt,
					),
				)
			if test.wantReplay {
				mock.ExpectCommit()
			} else {
				mock.ExpectRollback()
			}

			service, _ := NewMySQLService(db)
			claim, err := service.Claim(
				context.Background(),
				"usr_owner",
				"key-1",
				"POST",
				"/api/spaces",
				test.requestHash,
				time.Minute,
			)
			if !errors.Is(err, test.wantErr) {
				t.Fatalf("Claim() error = %v, want %v", err, test.wantErr)
			}
			if test.wantReplay && (claim.Snapshot == nil || claim.Snapshot.Status != 201) {
				t.Fatalf("replay = %+v", claim.Snapshot)
			}
			if err := mock.ExpectationsWereMet(); err != nil {
				t.Fatal(err)
			}
		})
	}
}
func TestMySQLServiceRejectsConcurrentDuplicateAsInProgress(t *testing.T) {
	db, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	mock.ExpectBegin()
	mock.ExpectQuery(regexp.QuoteMeta(
		`SELECT id FROM users WHERE public_id=? AND is_deleted=0`,
	)).WithArgs("usr_owner").WillReturnRows(
		sqlmock.NewRows([]string{"id"}).AddRow(uint64(7)),
	)
	mock.ExpectQuery(regexp.QuoteMeta(
		`SELECT method,path,request_hash,response_snapshot,expires_at
		   FROM idempotency_keys
		  WHERE user_id=? AND `+"`key`"+`=? FOR UPDATE`,
	)).WithArgs(uint64(7), "key-1").WillReturnRows(
		sqlmock.NewRows([]string{
			"method",
			"path",
			"request_hash",
			"response_snapshot",
			"expires_at",
		}).AddRow(
			"POST",
			"/api/assistant/conversations/conv_1/messages/stream",
			"hash",
			nil,
			time.Now().UTC().Add(time.Minute),
		),
	)
	mock.ExpectRollback()

	service, _ := NewMySQLService(db)
	_, err = service.Claim(
		context.Background(),
		"usr_owner",
		"key-1",
		"POST",
		"/api/assistant/conversations/conv_1/messages/stream",
		"hash",
		time.Minute,
	)
	if !errors.Is(err, ErrInProgress) {
		t.Fatalf("Claim() error = %v, want ErrInProgress", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}
