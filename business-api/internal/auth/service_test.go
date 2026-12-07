package auth

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func TestRegisterNormalizesUsernameAndStoresOnlyHashes(t *testing.T) {
	env := newTestEnvironment(t)
	session, err := env.service.Register(context.Background(), RegisterInput{
		Username: "  ＤＥＭＯ  ",
		Password: "secret-password",
		Grade:    " 考研 ",
		DeviceID: " android-device-1 ",
	})
	if err != nil {
		t.Fatalf("Register() error = %v", err)
	}

	if session.User.Username != "demo" {
		t.Fatalf("username = %q, want demo", session.User.Username)
	}
	if session.User.DisplayName != "demo" {
		t.Fatalf("displayName = %q, want normalized username default", session.User.DisplayName)
	}
	if session.User.Grade != "考研" {
		t.Fatalf("grade = %q, want trimmed grade", session.User.Grade)
	}
	if session.User.PublicID == "" {
		t.Fatal("publicId must not be empty")
	}
	if session.AccessToken != "access:"+session.User.PublicID {
		t.Fatalf("access token principal = %q, want publicId subject", session.AccessToken)
	}

	stored, err := env.repository.FindUserByNormalizedUsername(context.Background(), "demo")
	if err != nil {
		t.Fatalf("FindUserByNormalizedUsername() error = %v", err)
	}
	if stored.PasswordHash == "secret-password" || !strings.HasPrefix(stored.PasswordHash, "hashed:") {
		t.Fatalf("password was not stored as an opaque hash: %q", stored.PasswordHash)
	}
	if stored.PublicID != session.User.PublicID {
		t.Fatalf("stored publicId = %q, session publicId = %q", stored.PublicID, session.User.PublicID)
	}

	tokens := env.repository.RefreshTokensForUser(stored.ID)
	if len(tokens) != 1 {
		t.Fatalf("refresh token count = %d, want 1", len(tokens))
	}
	if tokens[0].TokenHash == session.RefreshToken {
		t.Fatal("plaintext refresh token was stored")
	}
	if tokens[0].TokenHash != env.generator.Hash(session.RefreshToken) {
		t.Fatal("stored refresh hash does not match the returned token")
	}
	if tokens[0].DeviceID != "android-device-1" {
		t.Fatalf("deviceId = %q, want trimmed device", tokens[0].DeviceID)
	}
	if !tokens[0].ExpiresAt.Equal(env.clock.Now().Add(DefaultRefreshTokenTTL)) {
		t.Fatalf("expiry = %s, want default 30-day TTL", tokens[0].ExpiresAt)
	}
}

func TestRegisterRejectsUsernameConflictAfterNormalization(t *testing.T) {
	env := newTestEnvironment(t)
	registerUser(t, env, "Demo", "device-1")

	_, err := env.service.Register(context.Background(), RegisterInput{
		Username: "  demo ",
		Password: "another-password",
		DeviceID: "device-2",
	})
	if !errors.Is(err, ErrUsernameConflict) {
		t.Fatalf("Register() error = %v, want ErrUsernameConflict", err)
	}
}

func TestLoginUsesOneInvalidCredentialsError(t *testing.T) {
	env := newTestEnvironment(t)
	session := registerUser(t, env, "demo", "device-1")

	if _, err := env.service.Login(context.Background(), LoginInput{
		Username: "missing",
		Password: "wrong",
		DeviceID: "device-2",
	}); !errors.Is(err, ErrInvalidCredentials) {
		t.Fatalf("unknown user error = %v, want ErrInvalidCredentials", err)
	}

	if _, err := env.service.Login(context.Background(), LoginInput{
		Username: "DEMO",
		Password: "wrong",
		DeviceID: "device-2",
	}); !errors.Is(err, ErrInvalidCredentials) {
		t.Fatalf("wrong password error = %v, want ErrInvalidCredentials", err)
	}

	loggedIn, err := env.service.Login(context.Background(), LoginInput{
		Username: " Demo ",
		Password: testPassword,
		DeviceID: "device-2",
	})
	if err != nil {
		t.Fatalf("Login() error = %v", err)
	}
	if loggedIn.User.PublicID != session.User.PublicID {
		t.Fatal("login changed the stable publicId")
	}
	if loggedIn.RefreshToken == session.RefreshToken {
		t.Fatal("login unexpectedly reused a refresh token")
	}
}

func TestRefreshRotatesAndReplayRevokesFamily(t *testing.T) {
	env := newTestEnvironment(t)
	first := registerUser(t, env, "demo", "device-1")

	second, err := env.service.Refresh(context.Background(), RefreshInput{
		RefreshToken: first.RefreshToken,
		DeviceID:     "device-1",
	})
	if err != nil {
		t.Fatalf("Refresh() error = %v", err)
	}
	if second.RefreshToken == first.RefreshToken {
		t.Fatal("refresh token was not rotated")
	}
	oldRecord, ok := env.repository.RefreshTokenByHash(env.generator.Hash(first.RefreshToken))
	if !ok {
		t.Fatal("old refresh record not found")
	}
	if oldRecord.RotatedTo == nil {
		t.Fatal("old token was not marked as rotated")
	}

	if _, err := env.service.Refresh(context.Background(), RefreshInput{
		RefreshToken: first.RefreshToken,
		DeviceID:     "device-1",
	}); !errors.Is(err, ErrRefreshReplay) {
		t.Fatalf("replay error = %v, want ErrRefreshReplay", err)
	}

	if _, err := env.service.Refresh(context.Background(), RefreshInput{
		RefreshToken: second.RefreshToken,
		DeviceID:     "device-1",
	}); !errors.Is(err, ErrInvalidRefreshToken) {
		t.Fatalf("successor after replay error = %v, want ErrInvalidRefreshToken", err)
	}
}

func TestConcurrentRefreshAllowsExactlyOneSuccess(t *testing.T) {
	env := newTestEnvironment(t)
	session := registerUser(t, env, "demo", "device-1")

	const workers = 12
	start := make(chan struct{})
	results := make(chan error, workers)
	successes := make(chan SessionDTO, workers)
	var waitGroup sync.WaitGroup
	for i := 0; i < workers; i++ {
		waitGroup.Add(1)
		go func() {
			defer waitGroup.Done()
			<-start
			rotated, err := env.service.Refresh(context.Background(), RefreshInput{
				RefreshToken: session.RefreshToken,
				DeviceID:     "device-1",
			})
			if err == nil {
				successes <- rotated
			}
			results <- err
		}()
	}
	close(start)
	waitGroup.Wait()
	close(results)
	close(successes)

	successCount := 0
	for err := range results {
		if err == nil {
			successCount++
			continue
		}
		if !errors.Is(err, ErrRefreshReplay) {
			t.Fatalf("concurrent loser error = %v, want ErrRefreshReplay", err)
		}
	}
	if successCount != 1 {
		t.Fatalf("successful refreshes = %d, want exactly 1", successCount)
	}

	var winner SessionDTO
	for rotated := range successes {
		winner = rotated
	}
	if _, err := env.service.Refresh(context.Background(), RefreshInput{
		RefreshToken: winner.RefreshToken,
		DeviceID:     "device-1",
	}); !errors.Is(err, ErrInvalidRefreshToken) {
		t.Fatalf("winner token after replay family revocation = %v, want ErrInvalidRefreshToken", err)
	}
}

func TestRefreshAndLogoutRequireMatchingDevice(t *testing.T) {
	env := newTestEnvironment(t)
	session := registerUser(t, env, "demo", "device-1")

	if _, err := env.service.Refresh(context.Background(), RefreshInput{
		RefreshToken: session.RefreshToken,
		DeviceID:     "device-2",
	}); !errors.Is(err, ErrInvalidRefreshToken) {
		t.Fatalf("wrong-device refresh error = %v, want ErrInvalidRefreshToken", err)
	}
	if err := env.service.LogoutCurrent(context.Background(), LogoutCurrentInput{
		UserPublicID: session.User.PublicID,
		RefreshToken: session.RefreshToken,
		DeviceID:     "device-2",
	}); !errors.Is(err, ErrInvalidRefreshToken) {
		t.Fatalf("wrong-device logout error = %v, want ErrInvalidRefreshToken", err)
	}
	other := registerUser(t, env, "otheruser", "device-1")
	if err := env.service.LogoutCurrent(context.Background(), LogoutCurrentInput{
		UserPublicID: other.User.PublicID,
		RefreshToken: session.RefreshToken,
		DeviceID:     "device-1",
	}); !errors.Is(err, ErrInvalidRefreshToken) {
		t.Fatalf("cross-user logout error = %v, want ErrInvalidRefreshToken", err)
	}

	if _, err := env.service.Refresh(context.Background(), RefreshInput{
		RefreshToken: session.RefreshToken,
		DeviceID:     "device-1",
	}); err != nil {
		t.Fatalf("token should survive mismatched-device attempts, Refresh() error = %v", err)
	}
}

func TestLogoutCurrentRevokesOnlyThatFamily(t *testing.T) {
	env := newTestEnvironment(t)
	first := registerUser(t, env, "demo", "device-1")
	second := loginUser(t, env, "demo", testPassword, "device-2")

	if err := env.service.LogoutCurrent(context.Background(), LogoutCurrentInput{
		UserPublicID: first.User.PublicID,
		RefreshToken: first.RefreshToken,
		DeviceID:     "device-1",
	}); err != nil {
		t.Fatalf("LogoutCurrent() error = %v", err)
	}

	if _, err := env.service.Refresh(context.Background(), RefreshInput{
		RefreshToken: first.RefreshToken,
		DeviceID:     "device-1",
	}); !errors.Is(err, ErrInvalidRefreshToken) {
		t.Fatalf("current-family refresh error = %v, want ErrInvalidRefreshToken", err)
	}
	if _, err := env.service.Refresh(context.Background(), RefreshInput{
		RefreshToken: second.RefreshToken,
		DeviceID:     "device-2",
	}); err != nil {
		t.Fatalf("other device must remain logged in, Refresh() error = %v", err)
	}
}

func TestLogoutAllRevokesEveryFamily(t *testing.T) {
	env := newTestEnvironment(t)
	first := registerUser(t, env, "demo", "device-1")
	second := loginUser(t, env, "demo", testPassword, "device-2")

	if err := env.service.LogoutAll(context.Background(), first.User.PublicID); err != nil {
		t.Fatalf("LogoutAll() error = %v", err)
	}

	for _, session := range []SessionDTO{first, second} {
		if _, err := env.service.Refresh(context.Background(), RefreshInput{
			RefreshToken: session.RefreshToken,
			DeviceID:     deviceForSession(session, first, second),
		}); !errors.Is(err, ErrInvalidRefreshToken) {
			t.Fatalf("Refresh() after logout-all error = %v, want ErrInvalidRefreshToken", err)
		}
	}
}

func TestUpdateProfileNormalizesAndKeepsPublicIDStable(t *testing.T) {
	env := newTestEnvironment(t)
	first := registerUser(t, env, "demo", "device-1")
	registerUser(t, env, "other", "device-2")

	username := "  NEW-NAME "
	displayName := "  New Display  "
	grade := "  英语  "
	updated, err := env.service.UpdateProfile(context.Background(), first.User.PublicID, UpdateProfileInput{
		Username:    &username,
		DisplayName: &displayName,
		Grade:       &grade,
	})
	if err != nil {
		t.Fatalf("UpdateProfile() error = %v", err)
	}
	if updated.PublicID != first.User.PublicID {
		t.Fatal("publicId changed during profile update")
	}
	if updated.Username != "new-name" {
		t.Fatalf("username = %q, want normalized new-name", updated.Username)
	}
	if updated.DisplayName != "New Display" || updated.Grade != "英语" {
		t.Fatalf("profile fields not trimmed: %+v", updated)
	}

	conflict := "OTHER"
	if _, err := env.service.UpdateProfile(context.Background(), first.User.PublicID, UpdateProfileInput{
		Username: &conflict,
	}); !errors.Is(err, ErrUsernameConflict) {
		t.Fatalf("conflicting username error = %v, want ErrUsernameConflict", err)
	}

	if _, err := env.service.Refresh(context.Background(), RefreshInput{
		RefreshToken: first.RefreshToken,
		DeviceID:     "device-1",
	}); err != nil {
		t.Fatalf("profile-only update must not revoke sessions, Refresh() error = %v", err)
	}
}

func TestPasswordChangeVerifiesCurrentPasswordAndRevokesAllSessions(t *testing.T) {
	env := newTestEnvironment(t)
	first := registerUser(t, env, "demo", "device-1")
	second := loginUser(t, env, "demo", testPassword, "device-2")

	wrongCurrent := "wrong-password"
	newPassword := "new-password"
	if _, err := env.service.UpdateProfile(context.Background(), first.User.PublicID, UpdateProfileInput{
		CurrentPassword: &wrongCurrent,
		NewPassword:     &newPassword,
	}); !errors.Is(err, ErrCurrentPasswordIncorrect) {
		t.Fatalf("wrong current password error = %v, want ErrCurrentPasswordIncorrect", err)
	}

	updated, err := env.service.UpdateProfile(context.Background(), first.User.PublicID, UpdateProfileInput{
		CurrentPassword: stringPointerForTest(testPassword),
		NewPassword:     &newPassword,
	})
	if err != nil {
		t.Fatalf("UpdateProfile(password) error = %v", err)
	}
	if updated.PublicID != first.User.PublicID {
		t.Fatal("password change changed publicId")
	}

	for _, session := range []SessionDTO{first, second} {
		if _, err := env.service.Refresh(context.Background(), RefreshInput{
			RefreshToken: session.RefreshToken,
			DeviceID:     deviceForSession(session, first, second),
		}); !errors.Is(err, ErrInvalidRefreshToken) {
			t.Fatalf("Refresh() after password change error = %v, want ErrInvalidRefreshToken", err)
		}
	}

	if _, err := env.service.Login(context.Background(), LoginInput{
		Username: "demo",
		Password: testPassword,
		DeviceID: "device-3",
	}); !errors.Is(err, ErrInvalidCredentials) {
		t.Fatalf("old-password login error = %v, want ErrInvalidCredentials", err)
	}
	if _, err := env.service.Login(context.Background(), LoginInput{
		Username: "demo",
		Password: newPassword,
		DeviceID: "device-3",
	}); err != nil {
		t.Fatalf("new-password login error = %v", err)
	}
}

func TestUpdateProfileRejectsInvalidPasswordCombinationAndNoop(t *testing.T) {
	env := newTestEnvironment(t)
	session := registerUser(t, env, "demo", "device-1")
	newPassword := "new-password"

	if _, err := env.service.UpdateProfile(context.Background(), session.User.PublicID, UpdateProfileInput{
		NewPassword: &newPassword,
	}); !errors.Is(err, ErrCurrentPasswordIncorrect) {
		t.Fatalf("missing current password error = %v, want ErrCurrentPasswordIncorrect", err)
	}
	if _, err := env.service.UpdateProfile(context.Background(), session.User.PublicID, UpdateProfileInput{
		CurrentPassword: stringPointerForTest(testPassword),
	}); !errors.Is(err, ErrInvalidInput) {
		t.Fatalf("current-password-only error = %v, want ErrInvalidInput", err)
	}
	if _, err := env.service.UpdateProfile(context.Background(), session.User.PublicID, UpdateProfileInput{}); !errors.Is(err, ErrInvalidInput) {
		t.Fatalf("no-op update error = %v, want ErrInvalidInput", err)
	}
}

func TestSecureRefreshTokenGeneratorNeverReturnsHashAsRawToken(t *testing.T) {
	generator := SecureRefreshTokenGenerator{}
	first, err := generator.NewToken()
	if err != nil {
		t.Fatalf("NewToken() error = %v", err)
	}
	second, err := generator.NewToken()
	if err != nil {
		t.Fatalf("NewToken() error = %v", err)
	}
	if first.Raw == "" || first.Hash == "" || first.ID == "" {
		t.Fatal("generator returned incomplete token material")
	}
	if first.Raw == first.Hash {
		t.Fatal("raw token and stored hash must differ")
	}
	if first.Raw == second.Raw || first.Hash == second.Hash || first.ID == second.ID {
		t.Fatal("generator reused token material")
	}
	if generator.Hash(first.Raw) != first.Hash {
		t.Fatal("Hash() is not deterministic")
	}
}

const testPassword = "secret-password"

type testEnvironment struct {
	service    *Service
	repository *MemoryRepository
	clock      *fixedClock
	generator  *fakeRefreshTokenGenerator
}

func newTestEnvironment(t *testing.T) *testEnvironment {
	t.Helper()
	repository := NewMemoryRepository()
	clock := &fixedClock{now: time.Date(2026, time.November, 21, 8, 0, 0, 0, time.UTC)}
	generator := &fakeRefreshTokenGenerator{}
	service, err := NewService(Dependencies{
		Repository:            repository,
		PasswordHasher:        fakePasswordHasher{},
		AccessTokenIssuer:     fakeAccessTokenIssuer{},
		RefreshTokenGenerator: generator,
		PublicIDGenerator:     &fakePublicIDGenerator{},
		Clock:                 clock,
	})
	if err != nil {
		t.Fatalf("NewService() error = %v", err)
	}
	return &testEnvironment{service: service, repository: repository, clock: clock, generator: generator}
}

func registerUser(t *testing.T, env *testEnvironment, username, deviceID string) SessionDTO {
	t.Helper()
	session, err := env.service.Register(context.Background(), RegisterInput{
		Username: username,
		Password: testPassword,
		DeviceID: deviceID,
	})
	if err != nil {
		t.Fatalf("Register() error = %v", err)
	}
	return session
}

func loginUser(t *testing.T, env *testEnvironment, username, password, deviceID string) SessionDTO {
	t.Helper()
	session, err := env.service.Login(context.Background(), LoginInput{
		Username: username,
		Password: password,
		DeviceID: deviceID,
	})
	if err != nil {
		t.Fatalf("Login() error = %v", err)
	}
	return session
}

func deviceForSession(session SessionDTO, sessions ...SessionDTO) string {
	for i, candidate := range sessions {
		if candidate.RefreshToken == session.RefreshToken {
			return fmt.Sprintf("device-%d", i+1)
		}
	}
	return ""
}

func stringPointerForTest(value string) *string { return &value }

type testClock interface {
	Now() time.Time
}

type fixedClock struct {
	mu  sync.Mutex
	now time.Time
}

func (c *fixedClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.now
}

type fakePasswordHasher struct{}

func (fakePasswordHasher) Hash(password string) (string, error) {
	return "hashed:" + password, nil
}

func (fakePasswordHasher) Verify(passwordHash, password string) (bool, error) {
	return passwordHash == "hashed:"+password, nil
}

type fakeAccessTokenIssuer struct{}

func (fakeAccessTokenIssuer) Issue(_ context.Context, principal AccessTokenPrincipal, _ time.Time) (IssuedAccessToken, error) {
	if principal.PublicID == "" {
		return IssuedAccessToken{}, errors.New("public ID missing")
	}
	return IssuedAccessToken{
		Token:     "access:" + principal.PublicID,
		ExpiresIn: 900,
	}, nil
}

type fakeRefreshTokenGenerator struct {
	next atomic.Int64
}

func (g *fakeRefreshTokenGenerator) NewFamilyID() (string, error) {
	return fmt.Sprintf("family-%d", g.next.Add(1)), nil
}

func (g *fakeRefreshTokenGenerator) NewToken() (GeneratedRefreshToken, error) {
	value := g.next.Add(1)
	raw := fmt.Sprintf("refresh-%d", value)
	return GeneratedRefreshToken{
		ID:   fmt.Sprintf("token-%d", value),
		Raw:  raw,
		Hash: g.Hash(raw),
	}, nil
}

func (g *fakeRefreshTokenGenerator) Hash(raw string) string {
	return "hash:" + raw
}

type fakePublicIDGenerator struct {
	next atomic.Int64
}

func (g *fakePublicIDGenerator) NewPublicID() (string, error) {
	return fmt.Sprintf("public-%d", g.next.Add(1)), nil
}
