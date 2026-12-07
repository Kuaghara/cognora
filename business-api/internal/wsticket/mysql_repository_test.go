package wsticket

import (
	"context"
	"database/sql"
	"errors"
	"regexp"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
)

func TestMySQLRepositoryCreateForActiveSpaceStoresOnlyHash(t *testing.T) {
	repository, mock := newWSTicketMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	expiresAt := now.Add(DefaultTTL)
	hash := fakeHash("raw-ticket")

	mock.ExpectBegin()
	mock.ExpectQuery(regexp.QuoteMeta(`
SELECT u.id, u.public_id, s.id, s.public_id
FROM users AS u
JOIN learning_spaces AS s ON s.user_id = u.id
WHERE u.public_id = ?
  AND u.is_deleted = 0
  AND s.is_active = 1
  AND s.is_deleted = 0
LIMIT 1
FOR UPDATE`)).
		WithArgs("usr_owner").
		WillReturnRows(sqlmock.NewRows([]string{
			"user_id", "user_public_id", "space_id", "space_public_id",
		}).AddRow(7, "usr_owner", 11, "space_current"))
	mock.ExpectExec("INSERT INTO ws_tickets").
		WithArgs(int64(7), int64(11), "RECITE", "recite_01", hash, expiresAt, now).
		WillReturnResult(sqlmock.NewResult(101, 1))
	mock.ExpectCommit()

	record, err := repository.CreateForActiveSpace(context.Background(), NewTicket{
		UserPublicID: "usr_owner",
		Purpose:      PurposeRecite,
		ResourceID:   "recite_01",
		TokenHash:    hash,
		CreatedAt:    now,
		ExpiresAt:    expiresAt,
	})
	if err != nil {
		t.Fatalf("CreateForActiveSpace() error = %v", err)
	}
	if record.InternalID != 101 || record.UserInternalID != 7 || record.SpaceInternalID != 11 {
		t.Fatalf("record IDs = %#v", record)
	}
	if record.UserPublicID != "usr_owner" || record.SpacePublicID != "space_current" {
		t.Fatalf("record public binding = %#v", record)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryCreateForActiveSpaceOmitsNullableResource(t *testing.T) {
	repository, mock := newWSTicketMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	expiresAt := now.Add(DefaultTTL)
	hash := fakeHash("assistant-ticket")

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT[\\s\\S]+FROM users AS u[\\s\\S]+FOR UPDATE").
		WithArgs("usr_owner").
		WillReturnRows(sqlmock.NewRows([]string{
			"user_id", "user_public_id", "space_id", "space_public_id",
		}).AddRow(7, "usr_owner", 11, "space_current"))
	mock.ExpectExec("INSERT INTO ws_tickets").
		WithArgs(int64(7), int64(11), "ASSISTANT", nil, hash, expiresAt, now).
		WillReturnResult(sqlmock.NewResult(102, 1))
	mock.ExpectCommit()

	_, err := repository.CreateForActiveSpace(context.Background(), NewTicket{
		UserPublicID: "usr_owner",
		Purpose:      PurposeAssistant,
		TokenHash:    hash,
		CreatedAt:    now,
		ExpiresAt:    expiresAt,
	})
	if err != nil {
		t.Fatalf("CreateForActiveSpace() error = %v", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryCreateForActiveSpaceReturnsNoActiveSpace(t *testing.T) {
	repository, mock := newWSTicketMySQLMock(t)
	now := time.Now().UTC()

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT[\\s\\S]+FROM users AS u[\\s\\S]+FOR UPDATE").
		WithArgs("usr_owner").
		WillReturnError(sql.ErrNoRows)
	mock.ExpectRollback()

	_, err := repository.CreateForActiveSpace(context.Background(), NewTicket{
		UserPublicID: "usr_owner",
		Purpose:      PurposeRecite,
		TokenHash:    fakeHash("ticket"),
		CreatedAt:    now,
		ExpiresAt:    now.Add(DefaultTTL),
	})
	if !errors.Is(err, ErrNoActiveSpace) {
		t.Fatalf("error = %v, want ErrNoActiveSpace", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryConsumeMarksTicketUsedAndReturnsTrustedBinding(t *testing.T) {
	repository, mock := newWSTicketMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	expiresAt := now.Add(30 * time.Second)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT[\\s\\S]+FROM ws_tickets AS t[\\s\\S]+FOR UPDATE").
		WithArgs(fakeHash("raw-ticket")).
		WillReturnRows(newTicketRows().
			AddRow(101, "usr_owner", "space_current", "RECITE", "recite_01", expiresAt, nil))
	mock.ExpectExec("UPDATE ws_tickets").
		WithArgs(now, int64(101), now).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	consumed, err := repository.Consume(context.Background(), ConsumeRequest{
		TokenHash:  fakeHash("raw-ticket"),
		Purpose:    PurposeRecite,
		ResourceID: "recite_01",
		Now:        now,
	})
	if err != nil {
		t.Fatalf("Consume() error = %v", err)
	}
	if consumed.UserPublicID != "usr_owner" || consumed.SpacePublicID != "space_current" {
		t.Fatalf("consumed binding = %#v", consumed)
	}
	if consumed.Purpose != PurposeRecite || consumed.ResourceID != "recite_01" {
		t.Fatalf("consumed purpose/resource = %#v", consumed)
	}
	if !consumed.ExpiresAt.Equal(expiresAt) {
		t.Fatalf("consumed expiry = %s, want %s", consumed.ExpiresAt, expiresAt)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryConsumeRejectsInvalidTicketReasonsUniformly(t *testing.T) {
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	tests := []struct {
		name       string
		expiresAt  time.Time
		usedAt     any
		purpose    string
		resourceID any
		request    ConsumeRequest
	}{
		{
			name:       "used",
			expiresAt:  now.Add(time.Minute),
			usedAt:     now.Add(-time.Second),
			purpose:    "RECITE",
			resourceID: "recite_01",
			request:    ConsumeRequest{TokenHash: fakeHash("ticket"), Purpose: PurposeRecite, ResourceID: "recite_01", Now: now},
		},
		{
			name:       "expired",
			expiresAt:  now,
			usedAt:     nil,
			purpose:    "RECITE",
			resourceID: "recite_01",
			request:    ConsumeRequest{TokenHash: fakeHash("ticket"), Purpose: PurposeRecite, ResourceID: "recite_01", Now: now},
		},
		{
			name:       "purpose mismatch",
			expiresAt:  now.Add(time.Minute),
			usedAt:     nil,
			purpose:    "READING",
			resourceID: "material_1",
			request:    ConsumeRequest{TokenHash: fakeHash("ticket"), Purpose: PurposeRecite, ResourceID: "material_1", Now: now},
		},
		{
			name:       "resource mismatch",
			expiresAt:  now.Add(time.Minute),
			usedAt:     nil,
			purpose:    "READING",
			resourceID: "material_1",
			request:    ConsumeRequest{TokenHash: fakeHash("ticket"), Purpose: PurposeReading, ResourceID: "material_2", Now: now},
		},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			repository, mock := newWSTicketMySQLMock(t)
			mock.ExpectBegin()
			mock.ExpectQuery("SELECT[\\s\\S]+FROM ws_tickets AS t[\\s\\S]+FOR UPDATE").
				WithArgs(test.request.TokenHash).
				WillReturnRows(newTicketRows().
					AddRow(101, "usr_owner", "space_current", test.purpose, test.resourceID, test.expiresAt, test.usedAt))
			mock.ExpectRollback()

			_, err := repository.Consume(context.Background(), test.request)
			if !errors.Is(err, ErrInvalidTicket) {
				t.Fatalf("error = %v, want ErrInvalidTicket", err)
			}
			if err := mock.ExpectationsWereMet(); err != nil {
				t.Fatal(err)
			}
		})
	}
}

func TestMySQLRepositoryConsumeTreatsMissingRowAndLostRaceAsInvalid(t *testing.T) {
	now := time.Now().UTC()

	t.Run("missing row", func(t *testing.T) {
		repository, mock := newWSTicketMySQLMock(t)
		mock.ExpectBegin()
		mock.ExpectQuery("SELECT[\\s\\S]+FROM ws_tickets AS t[\\s\\S]+FOR UPDATE").
			WithArgs(fakeHash("missing")).
			WillReturnError(sql.ErrNoRows)
		mock.ExpectRollback()

		_, err := repository.Consume(context.Background(), ConsumeRequest{
			TokenHash: fakeHash("missing"),
			Purpose:   PurposeRecite,
			Now:       now,
		})
		if !errors.Is(err, ErrInvalidTicket) {
			t.Fatalf("error = %v, want ErrInvalidTicket", err)
		}
		if err := mock.ExpectationsWereMet(); err != nil {
			t.Fatal(err)
		}
	})

	t.Run("lost update race", func(t *testing.T) {
		repository, mock := newWSTicketMySQLMock(t)
		mock.ExpectBegin()
		mock.ExpectQuery("SELECT[\\s\\S]+FROM ws_tickets AS t[\\s\\S]+FOR UPDATE").
			WithArgs(fakeHash("ticket")).
			WillReturnRows(newTicketRows().
				AddRow(101, "usr_owner", "space_current", "RECITE", nil, now.Add(time.Minute), nil))
		mock.ExpectExec("UPDATE ws_tickets").
			WithArgs(now, int64(101), now).
			WillReturnResult(sqlmock.NewResult(0, 0))
		mock.ExpectRollback()

		_, err := repository.Consume(context.Background(), ConsumeRequest{
			TokenHash: fakeHash("ticket"),
			Purpose:   PurposeRecite,
			Now:       now,
		})
		if !errors.Is(err, ErrInvalidTicket) {
			t.Fatalf("error = %v, want ErrInvalidTicket", err)
		}
		if err := mock.ExpectationsWereMet(); err != nil {
			t.Fatal(err)
		}
	})
}

func TestMySQLRepositoryRejectsInvalidInputsBeforeDatabaseAccess(t *testing.T) {
	repository, mock := newWSTicketMySQLMock(t)
	now := time.Now().UTC()

	_, err := repository.CreateForActiveSpace(context.Background(), NewTicket{
		UserPublicID: "usr_owner",
		Purpose:      PurposeRecite,
		TokenHash:    "plaintext-is-not-a-hash",
		CreatedAt:    now,
		ExpiresAt:    now.Add(DefaultTTL),
	})
	if !errors.Is(err, ErrInvalidInput) {
		t.Fatalf("CreateForActiveSpace() error = %v, want ErrInvalidInput", err)
	}
	_, err = repository.Consume(context.Background(), ConsumeRequest{
		TokenHash: fakeHash("ticket"),
		Purpose:   "INVALID",
		Now:       now,
	})
	if !errors.Is(err, ErrInvalidInput) {
		t.Fatalf("Consume() error = %v, want ErrInvalidInput", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func newWSTicketMySQLMock(t *testing.T) (*MySQLRepository, sqlmock.Sqlmock) {
	t.Helper()
	db, mock, err := sqlmock.New()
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

func newTicketRows() *sqlmock.Rows {
	return sqlmock.NewRows([]string{
		"id", "user_public_id", "space_public_id", "purpose",
		"resource_id", "expires_at", "used_at",
	})
}
