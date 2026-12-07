package auth_test

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/auth"
	"github.com/Kuaghara/cognora/business-api/internal/auth/authfake"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	"github.com/Kuaghara/cognora/business-api/internal/user"
	"github.com/Kuaghara/cognora/business-api/internal/user/userfake"
)

type stubSpaceResolver struct {
	spaceID string
	err     error
}

func (s stubSpaceResolver) ResolveActiveSpaceID(context.Context, string) (string, error) {
	return s.spaceID, s.err
}

func newTestAuthService(
	t *testing.T,
	clk *cognorautil.FixedClock,
	spaces auth.SpaceResolver,
) (*auth.Service, *authfake.Repo, *redisfake.Fake) {
	t.Helper()
	signer, err := security.NewAccessSigner(
		[]byte("0123456789abcdef0123456789abcdef"),
		15*time.Minute,
		clk,
	)
	if err != nil {
		t.Fatal(err)
	}
	tokRepo := authfake.New()
	rStore := redisfake.New(clk)
	svc := auth.NewService(auth.Deps{
		Users:       userfake.New(),
		Tokens:      tokRepo,
		Redis:       rStore,
		Spaces:      spaces,
		Signer:      signer,
		AccessTTL:   15 * time.Minute,
		RefreshTTL:  30 * 24 * time.Hour,
		WSTicketTTL: 60 * time.Second,
		Clock:       clk,
	})
	return svc, tokRepo, rStore
}

func TestRegisterLoginRefreshAndReplayRevocation(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	svc, tokRepo, _ := newTestAuthService(t, clk, stubSpaceResolver{spaceID: "sp-1"})
	ctx := context.Background()

	sess1, err := svc.Register(ctx, auth.RegisterInput{
		Username:    "Alice",
		Password:    "StrongPass!1",
		DisplayName: "Alice",
		DeviceID:    "dev-1",
	})
	if err != nil || sess1.AccessToken == "" || sess1.User.Username != "alice" {
		t.Fatalf("Register() = (%+v, %v)", sess1, err)
	}
	if _, err := svc.Register(ctx, auth.RegisterInput{
		Username: "ALICE",
		Password: "StrongPass!1",
		DeviceID: "dev-2",
	}); !errors.Is(err, user.ErrUsernameTaken) {
		t.Fatalf("duplicate register error = %v, want ErrUsernameTaken", err)
	}

	if _, err := svc.Login(ctx, auth.LoginInput{
		Username: "alice",
		Password: "WrongPassword1",
		DeviceID: "dev-1",
	}); !errors.Is(err, auth.ErrInvalidCreds) {
		t.Fatalf("wrong password error = %v, want 4010", err)
	}

	// Normal rotation produces a new refresh token.
	sess2, err := svc.Refresh(ctx, auth.RefreshInput{
		RefreshToken: sess1.RefreshToken,
		DeviceID:     "dev-1",
	})
	if err != nil || sess2.RefreshToken == sess1.RefreshToken {
		t.Fatalf("Refresh() = (%+v, %v)", sess2, err)
	}

	// Replaying the already-rotated sess1 refresh token must revoke the whole family (4011).
	if _, err := svc.Refresh(ctx, auth.RefreshInput{
		RefreshToken: sess1.RefreshToken,
		DeviceID:     "dev-1",
	}); !errors.Is(err, apperr.ErrTokenReplayed) {
		t.Fatalf("replay error = %v, want 4011", err)
	}

	// Consequently sess2's fresh token in the same family is now revoked too.
	if _, err := svc.Refresh(ctx, auth.RefreshInput{
		RefreshToken: sess2.RefreshToken,
		DeviceID:     "dev-1",
	}); !errors.Is(err, apperr.ErrTokenReplayed) {
		t.Fatalf("post-replay family token error = %v, want 4011", err)
	}
	if tokRepo.ActiveCount(1) != 0 {
		t.Fatalf("expected 0 active tokens after family revocation, got %d", tokRepo.ActiveCount(1))
	}
}

func TestPasswordUpdateRevokesAllAndCrossUserLogoutBlocked(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	svc, tokRepo, _ := newTestAuthService(t, clk, stubSpaceResolver{spaceID: "sp-1"})
	ctx := context.Background()

	s1, err := svc.Register(ctx, auth.RegisterInput{
		Username: "bob",
		Password: "OldPassword!1",
		DeviceID: "dev-a",
	})
	if err != nil {
		t.Fatal(err)
	}
	s2, err := svc.Register(ctx, auth.RegisterInput{
		Username: "carol",
		Password: "CarolPass!1",
		DeviceID: "dev-c",
	})
	if err != nil {
		t.Fatal(err)
	}

	// Cross-user logout must be rejected with 4030 and leave bob's token active.
	err = svc.Logout(ctx, s2.User.PublicID, auth.LogoutInput{
		RefreshToken: s1.RefreshToken,
		DeviceID:     "dev-a",
	})
	if !errors.Is(err, apperr.ErrForbidden) {
		t.Fatalf("cross-user logout error = %v, want 4030", err)
	}
	if tokRepo.ActiveCount(1) != 1 {
		t.Fatalf("bob token should remain active")
	}

	// Wrong current password rejected.
	badCur := "WrongOld!1"
	newPw := "NewPassword!2"
	if _, err := svc.UpdateProfile(ctx, s1.User.PublicID, auth.UpdateProfileInput{
		CurrentPassword: &badCur,
		NewPassword:     &newPw,
	}); !errors.Is(err, apperr.ErrUnauthenticated) {
		t.Fatalf("wrong old password error = %v, want 4010", err)
	}

	// Valid password change updates hash and revokes all sessions.
	goodCur := "OldPassword!1"
	newDisplay := "Bob Lin"
	prof, err := svc.UpdateProfile(ctx, s1.User.PublicID, auth.UpdateProfileInput{
		DisplayName:     &newDisplay,
		CurrentPassword: &goodCur,
		NewPassword:     &newPw,
	})
	if err != nil || prof.DisplayName != "Bob Lin" {
		t.Fatalf("UpdateProfile() = (%+v, %v)", prof, err)
	}
	if tokRepo.ActiveCount(1) != 0 {
		t.Fatalf("expected 0 active tokens after password change, got %d", tokRepo.ActiveCount(1))
	}
	if _, err := svc.Login(ctx, auth.LoginInput{
		Username: "bob",
		Password: newPw,
		DeviceID: "dev-b",
	}); err != nil {
		t.Fatalf("login with new password failed: %v", err)
	}
}

func TestIssueWSTicketAndRedisOneTimeConsume(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	svc, _, rStore := newTestAuthService(t, clk, stubSpaceResolver{spaceID: "sp-active"})
	ctx := context.Background()

	dto, err := svc.IssueWSTicket(ctx, "usr-1", auth.WSTicketInput{
		Purpose:    "recite",
		ResourceID: "art-1",
	})
	if err != nil || dto.Ticket == "" {
		t.Fatalf("IssueWSTicket() = (%+v, %v)", dto, err)
	}
	consumed, err := rStore.ConsumeWSTicket(ctx, cognorautil.SHA256Hex(dto.Ticket))
	if err != nil || consumed.SpaceID != "sp-active" || consumed.Purpose != "RECITE" {
		t.Fatalf("ConsumeWSTicket() = (%+v, %v)", consumed, err)
	}
	if _, err := rStore.ConsumeWSTicket(ctx, cognorautil.SHA256Hex(dto.Ticket)); !errors.Is(
		err,
		apperr.ErrWSTicketInvalid,
	) {
		t.Fatalf("second consume error = %v, want 4012", err)
	}

	noSpaceSvc, _, _ := newTestAuthService(t, clk, stubSpaceResolver{err: apperr.ErrNoActiveSpace})
	if _, err := noSpaceSvc.IssueWSTicket(ctx, "usr-1", auth.WSTicketInput{
		Purpose: auth.PurposeRecite,
	}); !errors.Is(err, apperr.ErrNoActiveSpace) {
		t.Fatalf("no active space error = %v, want 4091", err)
	}
}

func TestRefreshReplayCommitsRevocationInSQLTx(t *testing.T) {
	rawDB, mock, err := sqlmock.New()
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = rawDB.Close() }()

	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	now := time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)
	clk := &cognorautil.FixedClock{Current: now}
	signer, err := security.NewAccessSigner([]byte("0123456789abcdef0123456789abcdef"), 15*time.Minute, clk)
	if err != nil {
		t.Fatal(err)
	}
	svc := auth.NewService(auth.Deps{
		DB:     db,
		Users:  user.NewMySQLRepo(db),
		Tokens: auth.NewMySQLRepo(db),
		Signer: signer,
		Clock:  clk,
	})

	rotTo := uint64(2)
	mock.ExpectBegin()
	rows := sqlmock.NewRows([]string{
		"id", "user_id", "device_id", "family_id", "token_hash",
		"rotated_from", "rotated_to", "last_used_at", "expires_at", "revoked_at", "created_at",
	}).AddRow(1, 10, "dev-1", "fam-1", cognorautil.SHA256Hex("old-tok"), nil, rotTo, now, now.Add(time.Hour), now, now)
	mock.ExpectQuery("SELECT id, user_id, device_id").WillReturnRows(rows)
	mock.ExpectExec("UPDATE refresh_tokens").
		WithArgs(now, "fam-1").
		WillReturnResult(sqlmock.NewResult(0, 2))
	mock.ExpectCommit()

	_, err = svc.Refresh(context.Background(), auth.RefreshInput{
		RefreshToken: "old-tok",
		DeviceID:     "dev-1",
	})
	if !errors.Is(err, apperr.ErrTokenReplayed) {
		t.Fatalf("Refresh(replay) error = %v, want 4011", err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet sqlmock expectations: %v", err)
	}
}

func TestRegisterRejectsOversizedDisplayNameAndGrade(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	svc, _, _ := newTestAuthService(t, clk, stubSpaceResolver{spaceID: "sp-1"})
	ctx := context.Background()

	if _, err := svc.Register(ctx, auth.RegisterInput{
		Username:    "lenuser1",
		Password:    "StrongPass!1",
		DisplayName: strings.Repeat("昵", 65),
		DeviceID:    "dev-1",
	}); !errors.Is(err, apperr.Invalid("")) {
		t.Fatalf("Register(long display) error = %v, want 4000", err)
	}
	if _, err := svc.Register(ctx, auth.RegisterInput{
		Username: "lenuser2",
		Password: "StrongPass!1",
		Grade:    strings.Repeat("高", 33),
		DeviceID: "dev-1",
	}); !errors.Is(err, apperr.Invalid("")) {
		t.Fatalf("Register(long grade) error = %v, want 4000", err)
	}
}
