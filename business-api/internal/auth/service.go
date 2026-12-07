// Package auth implements the authentication domain service.
package auth

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/Kuaghara/complection/business-api/internal/user"
)

const (
	// DefaultRefreshTokenTTL matches the approved 30-day refresh lifetime.
	DefaultRefreshTokenTTL = 30 * 24 * time.Hour
	defaultAvatarKey       = "book"
	maxDeviceIDRunes       = 128
	maxProfileTextRunes    = 80
)

// Dependencies contains the replaceable boundaries required by Service.
type Dependencies struct {
	Repository            Repository
	PasswordHasher        PasswordHasher
	AccessTokenIssuer     AccessTokenIssuer
	RefreshTokenGenerator RefreshTokenGenerator
	PublicIDGenerator     PublicIDGenerator
	Clock                 Clock
}

// Option customizes Service behavior.
type Option func(*Service) error

// WithRefreshTokenTTL overrides the default refresh-token lifetime.
func WithRefreshTokenTTL(ttl time.Duration) Option {
	return func(service *Service) error {
		if ttl <= 0 {
			return fmt.Errorf("refresh token TTL must be positive")
		}
		service.refreshTokenTTL = ttl
		return nil
	}
}

// Service implements registration, login, refresh rotation, logout, and profile
// updates without depending on HTTP, JWT, bcrypt, or database implementations.
type Service struct {
	repository            Repository
	passwordHasher        PasswordHasher
	accessTokenIssuer     AccessTokenIssuer
	refreshTokenGenerator RefreshTokenGenerator
	publicIDGenerator     PublicIDGenerator
	clock                 Clock
	refreshTokenTTL       time.Duration
}

// NewService constructs an authentication service.
func NewService(dependencies Dependencies, options ...Option) (*Service, error) {
	if dependencies.Repository == nil {
		return nil, errors.New("auth repository is required")
	}
	if dependencies.PasswordHasher == nil {
		return nil, errors.New("password hasher is required")
	}
	if dependencies.AccessTokenIssuer == nil {
		return nil, errors.New("access token issuer is required")
	}
	if dependencies.RefreshTokenGenerator == nil {
		return nil, errors.New("refresh token generator is required")
	}
	if dependencies.PublicIDGenerator == nil {
		return nil, errors.New("public ID generator is required")
	}
	if dependencies.Clock == nil {
		dependencies.Clock = systemClock{}
	}

	service := &Service{
		repository:            dependencies.Repository,
		passwordHasher:        dependencies.PasswordHasher,
		accessTokenIssuer:     dependencies.AccessTokenIssuer,
		refreshTokenGenerator: dependencies.RefreshTokenGenerator,
		publicIDGenerator:     dependencies.PublicIDGenerator,
		clock:                 dependencies.Clock,
		refreshTokenTTL:       DefaultRefreshTokenTTL,
	}
	for _, option := range options {
		if option == nil {
			continue
		}
		if err := option(service); err != nil {
			return nil, err
		}
	}
	return service, nil
}

// Register creates a user and its first refresh family atomically.
func (s *Service) Register(ctx context.Context, input RegisterInput) (SessionDTO, error) {
	username, err := normalizeUsername(input.Username)
	if err != nil {
		return SessionDTO{}, err
	}
	deviceID, err := normalizeDeviceID(input.DeviceID)
	if err != nil {
		return SessionDTO{}, err
	}
	if err := validatePassword(input.Password); err != nil {
		return SessionDTO{}, err
	}
	displayName := strings.TrimSpace(input.DisplayName)
	if displayName == "" {
		displayName = username
	}
	if err := validateProfileText(displayName, "display name"); err != nil {
		return SessionDTO{}, err
	}
	grade := strings.TrimSpace(input.Grade)
	if err := validateOptionalProfileText(grade, "grade"); err != nil {
		return SessionDTO{}, err
	}

	passwordHash, err := s.passwordHasher.Hash(input.Password)
	if err != nil {
		return SessionDTO{}, fmt.Errorf("hash password: %w", err)
	}
	if passwordHash == "" {
		return SessionDTO{}, errors.New("password hasher returned an empty hash")
	}
	publicID, err := s.publicIDGenerator.NewPublicID()
	if err != nil {
		return SessionDTO{}, fmt.Errorf("generate public ID: %w", err)
	}
	if publicID == "" {
		return SessionDTO{}, errors.New("public ID generator returned an empty ID")
	}

	now := s.clock.Now().UTC()
	account := user.User{
		PublicID:     publicID,
		Username:     username,
		PasswordHash: passwordHash,
		DisplayName:  displayName,
		AvatarKey:    defaultAvatarKey,
		Grade:        grade,
		CreatedAt:    now,
		UpdatedAt:    now,
	}
	issuedAccess, err := s.issueAccessToken(ctx, account, now)
	if err != nil {
		return SessionDTO{}, err
	}
	refresh, rawRefresh, err := s.generateRefreshToken(now)
	if err != nil {
		return SessionDTO{}, err
	}
	refresh.UserID = 0
	refresh.DeviceID = deviceID
	familyID, err := s.refreshTokenGenerator.NewFamilyID()
	if err != nil {
		return SessionDTO{}, fmt.Errorf("generate refresh family: %w", err)
	}
	refresh.FamilyID = familyID

	stored, err := s.repository.CreateUserWithRefreshToken(ctx, account, refresh)
	if err != nil {
		if errors.Is(err, user.ErrUsernameConflict) {
			return SessionDTO{}, ErrUsernameConflict
		}
		return SessionDTO{}, err
	}
	return newSessionDTO(issuedAccess, rawRefresh, stored), nil
}

// Login verifies credentials and starts a refresh family for the device.
func (s *Service) Login(ctx context.Context, input LoginInput) (SessionDTO, error) {
	username, err := normalizeUsername(input.Username)
	if err != nil {
		return SessionDTO{}, ErrInvalidCredentials
	}
	deviceID, err := normalizeDeviceID(input.DeviceID)
	if err != nil {
		return SessionDTO{}, err
	}
	if err := validatePassword(input.Password); err != nil {
		return SessionDTO{}, ErrInvalidCredentials
	}

	account, err := s.repository.FindUserByNormalizedUsername(ctx, username)
	if err != nil {
		if errors.Is(err, user.ErrNotFound) {
			return SessionDTO{}, ErrInvalidCredentials
		}
		return SessionDTO{}, err
	}
	matches, err := s.passwordHasher.Verify(account.PasswordHash, input.Password)
	if err != nil {
		return SessionDTO{}, fmt.Errorf("verify password: %w", err)
	}
	if !matches {
		return SessionDTO{}, ErrInvalidCredentials
	}

	now := s.clock.Now().UTC()
	issuedAccess, err := s.issueAccessToken(ctx, account, now)
	if err != nil {
		return SessionDTO{}, err
	}
	refresh, rawRefresh, err := s.generateRefreshToken(now)
	if err != nil {
		return SessionDTO{}, err
	}
	familyID, err := s.refreshTokenGenerator.NewFamilyID()
	if err != nil {
		return SessionDTO{}, fmt.Errorf("generate refresh family: %w", err)
	}
	refresh.UserID = account.ID
	refresh.DeviceID = deviceID
	refresh.FamilyID = familyID
	if err := s.repository.CreateRefreshToken(ctx, refresh); err != nil {
		return SessionDTO{}, err
	}
	return newSessionDTO(issuedAccess, rawRefresh, account), nil
}

// Refresh atomically rotates one refresh token and returns a new token pair.
func (s *Service) Refresh(ctx context.Context, input RefreshInput) (SessionDTO, error) {
	if strings.TrimSpace(input.RefreshToken) == "" {
		return SessionDTO{}, ErrInvalidRefreshToken
	}
	deviceID, err := normalizeDeviceID(input.DeviceID)
	if err != nil {
		return SessionDTO{}, ErrInvalidRefreshToken
	}

	now := s.clock.Now().UTC()
	next, rawRefresh, err := s.generateRefreshToken(now)
	if err != nil {
		return SessionDTO{}, err
	}
	next.DeviceID = deviceID
	result, err := s.repository.RotateRefreshToken(ctx, RotateRefreshTokenRequest{
		CurrentTokenHash: s.refreshTokenGenerator.Hash(input.RefreshToken),
		DeviceID:         deviceID,
		NextToken:        next,
		Now:              now,
	})
	if err != nil {
		switch {
		case errors.Is(err, ErrRefreshReplay):
			return SessionDTO{}, ErrRefreshReplay
		case errors.Is(err, ErrInvalidRefreshToken):
			return SessionDTO{}, ErrInvalidRefreshToken
		default:
			return SessionDTO{}, err
		}
	}

	issuedAccess, err := s.issueAccessToken(ctx, result.User, now)
	if err != nil {
		return SessionDTO{}, err
	}
	return newSessionDTO(issuedAccess, rawRefresh, result.User), nil
}

// LogoutCurrent revokes the refresh family bound to the supplied device token
// only when it belongs to the authenticated user.
func (s *Service) LogoutCurrent(ctx context.Context, input LogoutCurrentInput) error {
	if strings.TrimSpace(input.RefreshToken) == "" {
		return ErrInvalidRefreshToken
	}
	deviceID, err := normalizeDeviceID(input.DeviceID)
	if err != nil {
		return ErrInvalidRefreshToken
	}
	account, err := s.findAuthenticatedUser(ctx, input.UserPublicID)
	if err != nil {
		return err
	}
	err = s.repository.RevokeRefreshFamily(
		ctx,
		account.ID,
		s.refreshTokenGenerator.Hash(input.RefreshToken),
		deviceID,
		s.clock.Now().UTC(),
	)
	if errors.Is(err, ErrInvalidRefreshToken) {
		return ErrInvalidRefreshToken
	}
	return err
}

// LogoutAll revokes every refresh family owned by the authenticated public ID.
func (s *Service) LogoutAll(ctx context.Context, userPublicID string) error {
	account, err := s.findAuthenticatedUser(ctx, userPublicID)
	if err != nil {
		return err
	}
	return s.repository.RevokeAllRefreshTokens(ctx, account.ID, s.clock.Now().UTC())
}

// UpdateProfile updates public profile fields and optionally changes the
// password. A password change verifies the current password and revokes every
// refresh family in the same repository transaction.
func (s *Service) UpdateProfile(ctx context.Context, userPublicID string, input UpdateProfileInput) (user.ProfileDTO, error) {
	account, err := s.findAuthenticatedUser(ctx, userPublicID)
	if err != nil {
		return user.ProfileDTO{}, err
	}

	patch, err := normalizeProfilePatch(input)
	if err != nil {
		return user.ProfileDTO{}, err
	}

	var passwordHash *string
	var revokeAt *time.Time
	if input.NewPassword != nil {
		if input.CurrentPassword == nil || *input.CurrentPassword == "" {
			return user.ProfileDTO{}, ErrCurrentPasswordIncorrect
		}
		if err := validatePassword(*input.NewPassword); err != nil {
			return user.ProfileDTO{}, err
		}
		matches, verifyErr := s.passwordHasher.Verify(account.PasswordHash, *input.CurrentPassword)
		if verifyErr != nil {
			return user.ProfileDTO{}, fmt.Errorf("verify current password: %w", verifyErr)
		}
		if !matches {
			return user.ProfileDTO{}, ErrCurrentPasswordIncorrect
		}
		hashed, hashErr := s.passwordHasher.Hash(*input.NewPassword)
		if hashErr != nil {
			return user.ProfileDTO{}, fmt.Errorf("hash new password: %w", hashErr)
		}
		if hashed == "" {
			return user.ProfileDTO{}, errors.New("password hasher returned an empty hash")
		}
		passwordHash = &hashed
		now := s.clock.Now().UTC()
		revokeAt = &now
	} else if input.CurrentPassword != nil {
		return user.ProfileDTO{}, ErrInvalidInput
	}

	if patchIsEmpty(patch) && passwordHash == nil {
		return user.ProfileDTO{}, ErrInvalidInput
	}

	updated, err := s.repository.ApplyProfileUpdate(ctx, ApplyProfileUpdateRequest{
		UserID:              account.ID,
		Patch:               patch,
		PasswordHash:        passwordHash,
		UpdatedAt:           s.clock.Now().UTC(),
		RevokeAllSessionsAt: revokeAt,
	})
	if err != nil {
		if errors.Is(err, user.ErrUsernameConflict) {
			return user.ProfileDTO{}, ErrUsernameConflict
		}
		if errors.Is(err, user.ErrNotFound) {
			return user.ProfileDTO{}, ErrUserNotFound
		}
		return user.ProfileDTO{}, err
	}
	return updated.ToProfileDTO(), nil
}

func (s *Service) generateRefreshToken(now time.Time) (RefreshTokenRecord, string, error) {
	material, err := s.refreshTokenGenerator.NewToken()
	if err != nil {
		return RefreshTokenRecord{}, "", fmt.Errorf("generate refresh token: %w", err)
	}
	if material.ID == "" || material.Raw == "" || material.Hash == "" {
		return RefreshTokenRecord{}, "", errors.New("refresh token generator returned incomplete material")
	}
	record := RefreshTokenRecord{
		ID:        material.ID,
		TokenHash: material.Hash,
		CreatedAt: now,
		ExpiresAt: now.Add(s.refreshTokenTTL),
	}
	return record, material.Raw, nil
}

func (s *Service) issueAccessToken(ctx context.Context, account user.User, now time.Time) (IssuedAccessToken, error) {
	issued, err := s.accessTokenIssuer.Issue(ctx, AccessTokenPrincipal{
		PublicID: account.PublicID,
		Username: account.Username,
	}, now)
	if err != nil {
		return IssuedAccessToken{}, fmt.Errorf("issue access token: %w", err)
	}
	if issued.Token == "" || issued.ExpiresIn <= 0 {
		return IssuedAccessToken{}, errors.New("access token issuer returned invalid token metadata")
	}
	return issued, nil
}

func (s *Service) findAuthenticatedUser(ctx context.Context, publicID string) (user.User, error) {
	if strings.TrimSpace(publicID) == "" {
		return user.User{}, ErrUserNotFound
	}
	account, err := s.repository.FindUserByPublicID(ctx, publicID)
	if err != nil {
		if errors.Is(err, user.ErrNotFound) {
			return user.User{}, ErrUserNotFound
		}
		return user.User{}, err
	}
	return account, nil
}

func normalizeUsername(raw string) (string, error) {
	username := user.NormalizeUsername(raw)
	if err := user.ValidateNormalizedUsername(username); err != nil {
		return "", ErrInvalidInput
	}
	return username, nil
}

func normalizeDeviceID(raw string) (string, error) {
	deviceID := strings.TrimSpace(raw)
	if deviceID == "" || utf8.RuneCountInString(deviceID) > maxDeviceIDRunes {
		return "", ErrInvalidInput
	}
	for _, r := range deviceID {
		if unicode.IsControl(r) {
			return "", ErrInvalidInput
		}
	}
	return deviceID, nil
}

func validatePassword(password string) error {
	if password == "" {
		return ErrInvalidInput
	}
	return nil
}

func validateProfileText(value, field string) error {
	if value == "" || utf8.RuneCountInString(value) > maxProfileTextRunes {
		return fmt.Errorf("%w: invalid %s", ErrInvalidInput, field)
	}
	for _, r := range value {
		if unicode.IsControl(r) {
			return fmt.Errorf("%w: invalid %s", ErrInvalidInput, field)
		}
	}
	return nil
}

func validateOptionalProfileText(value, field string) error {
	if value == "" {
		return nil
	}
	return validateProfileText(value, field)
}

func normalizeProfilePatch(input UpdateProfileInput) (user.ProfilePatch, error) {
	var patch user.ProfilePatch
	if input.Username != nil {
		username, err := normalizeUsername(*input.Username)
		if err != nil {
			return user.ProfilePatch{}, err
		}
		patch.Username = &username
	}
	if input.DisplayName != nil {
		displayName := strings.TrimSpace(*input.DisplayName)
		if err := validateProfileText(displayName, "display name"); err != nil {
			return user.ProfilePatch{}, err
		}
		patch.DisplayName = &displayName
	}
	if input.AvatarKey != nil {
		avatarKey := strings.TrimSpace(*input.AvatarKey)
		if err := validateProfileText(avatarKey, "avatar key"); err != nil {
			return user.ProfilePatch{}, err
		}
		patch.AvatarKey = &avatarKey
	}
	if input.Grade != nil {
		grade := strings.TrimSpace(*input.Grade)
		if err := validateOptionalProfileText(grade, "grade"); err != nil {
			return user.ProfilePatch{}, err
		}
		patch.Grade = &grade
	}
	return patch, nil
}

func patchIsEmpty(patch user.ProfilePatch) bool {
	return patch.Username == nil && patch.DisplayName == nil && patch.AvatarKey == nil && patch.Grade == nil
}

func newSessionDTO(access IssuedAccessToken, rawRefresh string, account user.User) SessionDTO {
	return SessionDTO{
		AccessToken:          access.Token,
		RefreshToken:         rawRefresh,
		AccessTokenExpiresIn: access.ExpiresIn,
		User:                 account.ToProfileDTO(),
	}
}

type systemClock struct{}

func (systemClock) Now() time.Time { return time.Now() }
