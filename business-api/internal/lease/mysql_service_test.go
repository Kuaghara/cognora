package lease

import (
	"context"
	"database/sql"
	"errors"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
)

func TestMySQLServiceRegistersNewGeneration(t *testing.T) {
	db, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New() error = %v", err)
	}
	defer db.Close()
	service, err := NewMySQLService(db)
	if err != nil {
		t.Fatalf("NewMySQLService() error = %v", err)
	}
	record := testRecord()

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT u.id,s.id").
		WithArgs(record.UserPublicID, record.SpacePublicID).
		WillReturnRows(sqlmock.NewRows([]string{"id", "id"}).AddRow(7, 9))
	mock.ExpectQuery("SELECT lease_id,lease_generation FROM run_leases").
		WithArgs(record.RunID).
		WillReturnError(sql.ErrNoRows)
	mock.ExpectExec("INSERT INTO run_leases").
		WithArgs(
			record.RunID,
			record.LeaseID,
			record.Generation,
			7,
			9,
			record.ConversationID,
			record.ExpiresAt,
			sqlmock.AnyArg(),
			sqlmock.AnyArg(),
		).
		WillReturnResult(sqlmock.NewResult(1, 1))
	mock.ExpectCommit()

	if err := service.Register(context.Background(), record); err != nil {
		t.Fatalf("Register() error = %v", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLServiceRejectsInactiveLease(t *testing.T) {
	db, mock, err := sqlmock.New()
	if err != nil {
		t.Fatalf("sqlmock.New() error = %v", err)
	}
	defer db.Close()
	service, err := NewMySQLService(db)
	if err != nil {
		t.Fatalf("NewMySQLService() error = %v", err)
	}
	record := testRecord()

	mock.ExpectQuery("SELECT 1[\\s\\S]+FROM run_leases l").
		WithArgs(
			record.RunID,
			record.LeaseID,
			record.Generation,
			record.UserPublicID,
			record.SpacePublicID,
			record.ConversationID,
			sqlmock.AnyArg(),
		).
		WillReturnError(sql.ErrNoRows)

	if err := service.Validate(context.Background(), record); !errors.Is(err, ErrInactive) {
		t.Fatalf("Validate() error = %v, want ErrInactive", err)
	}
}

func testRecord() Record {
	return Record{
		RunID:          "run-1",
		LeaseID:        "lease-1",
		Generation:     2,
		UserPublicID:   "user-public",
		SpacePublicID:  "space-public",
		ConversationID: "conversation-1",
		ExpiresAt:      time.Now().UTC().Add(time.Minute),
	}
}
