package auth

import (
	"context"
	"database/sql"
	"errors"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	mysqldriver "github.com/go-sql-driver/mysql"

	"github.com/Kuaghara/complection/business-api/internal/user"
)

func TestMySQLRepositoryCreateUserWithRefreshToken(t *testing.T) {
	repository, mock := newAuthMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	account := user.User{
		PublicID:     "usr_012345678901234567890",
		Username:     "demo",
		PasswordHash: "bcrypt-hash",
		DisplayName:  "Demo",
		AvatarKey:    "book",
		Grade:        "研",
		CreatedAt:    now,
		UpdatedAt:    now,
	}
	refresh := RefreshTokenRecord{
		TokenHash: "refresh-hash",
		DeviceID:  "device-1",
		FamilyID:  "fam_01234567890123456789",
		CreatedAt: now,
		ExpiresAt: now.Add(30 * 24 * time.Hour),
	}

	mock.ExpectBegin()
	mock.ExpectExec("INSERT INTO users").
		WithArgs(
			account.PublicID,
			account.Username,
			account.PasswordHash,
			account.DisplayName,
			account.AvatarKey,
			account.Grade,
			account.CreatedAt,
			account.UpdatedAt,
		).
		WillReturnResult(sqlmock.NewResult(42, 1))
	mock.ExpectExec("INSERT INTO refresh_tokens").
		WithArgs(
			int64(42),
			refresh.DeviceID,
			refresh.FamilyID,
			refresh.TokenHash,
			nil,
			nil,
			refresh.ExpiresAt,
			nil,
			refresh.CreatedAt,
		).
		WillReturnResult(sqlmock.NewResult(7, 1))
	mock.ExpectCommit()

	stored, err := repository.CreateUserWithRefreshToken(context.Background(), account, refresh)
	if err != nil {
		t.Fatalf("CreateUserWithRefreshToken() error = %v", err)
	}
	if stored.ID != 42 || stored.PublicID != account.PublicID || stored.PasswordHash != account.PasswordHash {
		t.Fatalf("stored user = %#v", stored)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryDuplicateUsernameRollsBackAsConflict(t *testing.T) {
	repository, mock := newAuthMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)

	mock.ExpectBegin()
	mock.ExpectExec("INSERT INTO users").
		WillReturnError(&mysqldriver.MySQLError{
			Number:  1062,
			Message: "Duplicate entry 'demo' for key 'users.uk_users_username'",
		})
	mock.ExpectRollback()

	_, err := repository.CreateUserWithRefreshToken(context.Background(), user.User{
		PublicID:     "usr_012345678901234567890",
		Username:     "demo",
		PasswordHash: "hash",
		AvatarKey:    "book",
		CreatedAt:    now,
		UpdatedAt:    now,
	}, RefreshTokenRecord{
		TokenHash: "hash",
		DeviceID:  "device-1",
		FamilyID:  "fam_01234567890123456789",
		CreatedAt: now,
		ExpiresAt: now.Add(time.Hour),
	})
	if !errors.Is(err, user.ErrUsernameConflict) {
		t.Fatalf("error = %v, want user.ErrUsernameConflict", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryFindUserMapsNullableProfileColumns(t *testing.T) {
	repository, mock := newAuthMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	mock.ExpectQuery("SELECT id, public_id, username, password_hash").
		WithArgs("demo").
		WillReturnRows(sqlmock.NewRows([]string{
			"id", "public_id", "username", "password_hash", "display_name",
			"avatar_key", "grade", "created_at", "updated_at",
		}).AddRow(9, "usr_public", "demo", "hash", nil, "book", nil, now, now))

	account, err := repository.FindUserByNormalizedUsername(context.Background(), "demo")
	if err != nil {
		t.Fatalf("FindUserByNormalizedUsername() error = %v", err)
	}
	if account.DisplayName != "" || account.Grade != "" {
		t.Fatalf("nullable profile values = %#v", account)
	}
	if account.PublicID != "usr_public" || account.ID != 9 {
		t.Fatalf("account = %#v", account)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryRotateRefreshToken(t *testing.T) {
	repository, mock := newAuthMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	expiresAt := now.Add(30 * 24 * time.Hour)
	request := RotateRefreshTokenRequest{
		CurrentTokenHash: "current-hash",
		DeviceID:         "device-1",
		NextToken: RefreshTokenRecord{
			TokenHash: "next-hash",
			DeviceID:  "device-1",
			CreatedAt: now,
			ExpiresAt: expiresAt,
		},
		Now: now,
	}

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT[\\s\\S]+FROM refresh_tokens AS rt[\\s\\S]+FOR UPDATE").
		WithArgs(request.CurrentTokenHash).
		WillReturnRows(sqlmock.NewRows([]string{
			"rt_id", "user_id", "device_id", "family_id", "token_hash",
			"rotated_to", "expires_at", "revoked_at",
			"u_id", "public_id", "username", "password_hash", "display_name",
			"avatar_key", "grade", "created_at", "updated_at",
		}).AddRow(
			11, 42, "device-1", "fam_family", "current-hash",
			nil, expiresAt, nil,
			42, "usr_public", "demo", "hash", "Demo", "book", "研", now, now,
		))
	mock.ExpectExec("INSERT INTO refresh_tokens").
		WithArgs(
			int64(42), "device-1", "fam_family", "next-hash", int64(11),
			nil, expiresAt, nil, now,
		).
		WillReturnResult(sqlmock.NewResult(12, 1))
	mock.ExpectExec("UPDATE refresh_tokens").
		WithArgs(int64(12), now, now, int64(11)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectCommit()

	result, err := repository.RotateRefreshToken(context.Background(), request)
	if err != nil {
		t.Fatalf("RotateRefreshToken() error = %v", err)
	}
	if result.User.PublicID != "usr_public" || result.User.ID != 42 || result.FamilyID != "fam_family" {
		t.Fatalf("rotation result = %#v", result)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryRefreshReplayRevokesFamilyBeforeReturning(t *testing.T) {
	repository, mock := newAuthMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	expiresAt := now.Add(30 * 24 * time.Hour)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT[\\s\\S]+FROM refresh_tokens AS rt[\\s\\S]+FOR UPDATE").
		WithArgs("current-hash").
		WillReturnRows(sqlmock.NewRows([]string{
			"rt_id", "user_id", "device_id", "family_id", "token_hash",
			"rotated_to", "expires_at", "revoked_at",
			"u_id", "public_id", "username", "password_hash", "display_name",
			"avatar_key", "grade", "created_at", "updated_at",
		}).AddRow(
			11, 42, "device-1", "fam_family", "current-hash",
			12, expiresAt, now,
			42, "usr_public", "demo", "hash", "Demo", "book", "研", now, now,
		))
	mock.ExpectExec("UPDATE refresh_tokens").
		WithArgs(now, "fam_family").
		WillReturnResult(sqlmock.NewResult(0, 2))
	mock.ExpectCommit()

	_, err := repository.RotateRefreshToken(context.Background(), RotateRefreshTokenRequest{
		CurrentTokenHash: "current-hash",
		DeviceID:         "device-1",
		NextToken: RefreshTokenRecord{
			TokenHash: "next-hash",
			DeviceID:  "device-1",
			CreatedAt: now,
			ExpiresAt: expiresAt,
		},
		Now: now,
	})
	if !errors.Is(err, ErrRefreshReplay) {
		t.Fatalf("error = %v, want ErrRefreshReplay", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryRefreshDeviceMismatchRollsBack(t *testing.T) {
	repository, mock := newAuthMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	expiresAt := now.Add(time.Hour)

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT[\\s\\S]+FROM refresh_tokens AS rt[\\s\\S]+FOR UPDATE").
		WithArgs("current-hash").
		WillReturnRows(sqlmock.NewRows([]string{
			"rt_id", "user_id", "device_id", "family_id", "token_hash",
			"rotated_to", "expires_at", "revoked_at",
			"u_id", "public_id", "username", "password_hash", "display_name",
			"avatar_key", "grade", "created_at", "updated_at",
		}).AddRow(
			11, 42, "device-1", "fam_family", "current-hash",
			nil, expiresAt, nil,
			42, "usr_public", "demo", "hash", "Demo", "book", "研", now, now,
		))
	mock.ExpectRollback()

	_, err := repository.RotateRefreshToken(context.Background(), RotateRefreshTokenRequest{
		CurrentTokenHash: "current-hash",
		DeviceID:         "device-2",
		NextToken: RefreshTokenRecord{
			TokenHash: "next-hash",
			DeviceID:  "device-2",
			CreatedAt: now,
			ExpiresAt: expiresAt,
		},
		Now: now,
	})
	if !errors.Is(err, ErrInvalidRefreshToken) {
		t.Fatalf("error = %v, want ErrInvalidRefreshToken", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryApplyProfileUpdateRevokesAllSessionsInTransaction(t *testing.T) {
	repository, mock := newAuthMySQLMock(t)
	now := time.Date(2026, 11, 21, 10, 0, 0, 0, time.UTC)
	username := "new-demo"
	displayName := "New Demo"
	passwordHash := "new-password-hash"

	mock.ExpectBegin()
	mock.ExpectQuery("SELECT id, public_id, username, password_hash").
		WithArgs(int64(42)).
		WillReturnRows(sqlmock.NewRows([]string{
			"id", "public_id", "username", "password_hash", "display_name",
			"avatar_key", "grade", "created_at", "updated_at",
		}).AddRow(42, "usr_public", "demo", "old-hash", "Demo", "book", "研", now, now))
	mock.ExpectExec("UPDATE users").
		WithArgs(username, displayName, "book", "研", passwordHash, now, int64(42)).
		WillReturnResult(sqlmock.NewResult(0, 1))
	mock.ExpectExec("UPDATE refresh_tokens").
		WithArgs(now, int64(42)).
		WillReturnResult(sqlmock.NewResult(0, 3))
	mock.ExpectCommit()

	account, err := repository.ApplyProfileUpdate(context.Background(), ApplyProfileUpdateRequest{
		UserID: 42,
		Patch: user.ProfilePatch{
			Username:    &username,
			DisplayName: &displayName,
		},
		PasswordHash:        &passwordHash,
		UpdatedAt:           now,
		RevokeAllSessionsAt: &now,
	})
	if err != nil {
		t.Fatalf("ApplyProfileUpdate() error = %v", err)
	}
	if account.Username != username || account.DisplayName != displayName || account.PasswordHash != passwordHash {
		t.Fatalf("updated account = %#v", account)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func TestMySQLRepositoryFindUserMapsNoRows(t *testing.T) {
	repository, mock := newAuthMySQLMock(t)
	mock.ExpectQuery("SELECT id, public_id, username, password_hash").
		WithArgs("missing").
		WillReturnError(sql.ErrNoRows)

	_, err := repository.FindUserByNormalizedUsername(context.Background(), "missing")
	if !errors.Is(err, user.ErrNotFound) {
		t.Fatalf("error = %v, want user.ErrNotFound", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatal(err)
	}
}

func newAuthMySQLMock(t *testing.T) (*MySQLRepository, sqlmock.Sqlmock) {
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
