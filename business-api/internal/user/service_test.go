package user_test

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/user"
	"github.com/Kuaghara/cognora/business-api/internal/user/userfake"
)

func TestServiceProfileAndActorResolution(t *testing.T) {
	repo := userfake.New()
	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	clk := &cognorautil.FixedClock{Current: now}
	svc := user.NewService(repo, clk)
	ctx := context.Background()

	u1, err := repo.Create(ctx, user.User{
		PublicID:     "01J00000000000000000000001",
		Username:     "alice",
		PasswordHash: "hashed",
		DisplayName:  "Alice",
		Grade:        "大三",
	})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := repo.Create(ctx, user.User{
		PublicID: "01J00000000000000000000002",
		Username: "bob",
	}); err != nil {
		t.Fatal(err)
	}

	gotID, err := svc.ResolveActorID(ctx, u1.PublicID)
	if err != nil || gotID != u1.ID {
		t.Fatalf("ResolveActorID() = (%d, %v), want %d", gotID, err, u1.ID)
	}
	if _, err := svc.ResolveActorID(ctx, ""); !errors.Is(err, apperr.ErrUnauthenticated) {
		t.Fatalf("empty actor error = %v, want 4010", err)
	}
	if _, err := svc.GetProfile(ctx, "missing"); !errors.Is(err, user.ErrNotFound) {
		t.Fatalf("missing user error = %v, want 4040", err)
	}

	newDisplay := "Alice Chen"
	emptyGrade := ""
	prof, err := svc.UpdateProfile(ctx, u1.PublicID, user.Patch{
		DisplayName: &newDisplay,
		Grade:       &emptyGrade,
	})
	if err != nil || prof.DisplayName != "Alice Chen" || prof.Grade != "" {
		t.Fatalf("UpdateProfile() = (%+v, %v)", prof, err)
	}

	dupName := "BOB"
	_, dupErr := svc.UpdateProfile(ctx, u1.PublicID, user.Patch{Username: &dupName})
	if !errors.Is(dupErr, user.ErrUsernameTaken) {
		t.Fatalf("duplicate username error = %v, want ErrUsernameTaken", dupErr)
	}
}

func TestMySQLRepoCRUD(t *testing.T) {
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = rawDB.Close() }()

	repo := user.NewMySQLRepo(database.New(sqlx.NewDb(rawDB, "mysql")))
	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)

	mock.ExpectExec("INSERT INTO users").
		WillReturnResult(sqlmock.NewResult(7, 1))
	created, err := repo.Create(context.Background(), user.User{
		PublicID:     "01J00000000000000000000007",
		Username:     "kate",
		PasswordHash: "hash",
		CreatedAt:    now,
	})
	if err != nil || created.ID != 7 {
		t.Fatalf("Create() = (%+v, %v)", created, err)
	}

	rows := sqlmock.NewRows([]string{
		"id", "public_id", "username", "password_hash",
		"display_name", "avatar_key", "grade", "is_deleted", "created_at", "updated_at",
	}).AddRow(7, created.PublicID, "kate", "hash", "Kate", "book", "", false, now, now)
	mock.ExpectQuery("SELECT id, public_id, username").
		WithArgs(created.PublicID).
		WillReturnRows(rows)

	found, err := repo.FindByPublicID(context.Background(), created.PublicID)
	if err != nil || found.Username != "kate" || found.DisplayName != "Kate" {
		t.Fatalf("FindByPublicID() = (%+v, %v)", found, err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet expectations: %v", err)
	}
}
