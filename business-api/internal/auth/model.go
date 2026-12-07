package auth

import (
	"context"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/user"
)

// SessionDTO is the token response shared by register, login, and refresh.
type SessionDTO struct {
	AccessToken          string          `json:"accessToken"`
	RefreshToken         string          `json:"refreshToken"`
	AccessTokenExpiresIn int64           `json:"accessTokenExpiresIn"`
	User                 user.ProfileDTO `json:"user"`
}

// RegisterInput is the domain input for account registration.
type RegisterInput struct {
	Username    string
	Password    string
	DisplayName string
	Grade       string
	DeviceID    string
}

// LoginInput is the domain input for password login.
type LoginInput struct {
	Username string
	Password string
	DeviceID string
}

// RefreshInput rotates a refresh token for one device.
type RefreshInput struct {
	RefreshToken string
	DeviceID     string
}

// LogoutCurrentInput identifies the refresh family to revoke.
type LogoutCurrentInput struct {
	UserPublicID string
	RefreshToken string
	DeviceID     string
}

// UpdateProfileInput contains optional profile and password changes. Current
// password is required only when NewPassword is non-nil.
type UpdateProfileInput struct {
	Username        *string
	DisplayName     *string
	AvatarKey       *string
	Grade           *string
	CurrentPassword *string
	NewPassword     *string
}

// IssuedAccessToken is the adapter-neutral result of access-token creation.
type IssuedAccessToken struct {
	Token     string
	ExpiresIn int64
}

// AccessTokenPrincipal contains only stable public identity. Implementations
// must not receive or serialize the internal database ID.
type AccessTokenPrincipal struct {
	PublicID string
	Username string
}

// PasswordHasher isolates password hashing from the unfinished security package.
type PasswordHasher interface {
	Hash(password string) (string, error)
	Verify(passwordHash, password string) (bool, error)
}

// AccessTokenIssuer isolates JWT implementation details from the domain service.
type AccessTokenIssuer interface {
	Issue(ctx context.Context, principal AccessTokenPrincipal, now time.Time) (IssuedAccessToken, error)
}

// GeneratedRefreshToken contains the one-time plaintext token plus its storage
// hash. Only Hash may cross the Repository boundary.
type GeneratedRefreshToken struct {
	ID   string
	Raw  string
	Hash string
}

// RefreshTokenGenerator creates opaque refresh-token material and hashes input
// tokens for lookup. Hash must be deterministic.
type RefreshTokenGenerator interface {
	NewFamilyID() (string, error)
	NewToken() (GeneratedRefreshToken, error)
	Hash(raw string) string
}

// PublicIDGenerator creates immutable external user identifiers.
type PublicIDGenerator interface {
	NewPublicID() (string, error)
}

// Clock makes token expiry and rotation tests deterministic.
type Clock interface {
	Now() time.Time
}

// RefreshTokenRecord is the persistence representation. It deliberately has no
// plaintext token field: only TokenHash may be stored.
type RefreshTokenRecord struct {
	ID          string
	UserID      int64
	DeviceID    string
	FamilyID    string
	TokenHash   string
	RotatedFrom *string
	RotatedTo   *string
	LastUsedAt  *time.Time
	CreatedAt   time.Time
	ExpiresAt   time.Time
	RevokedAt   *time.Time
}

// RotateRefreshTokenRequest asks the repository to atomically consume one
// token and insert its successor.
type RotateRefreshTokenRequest struct {
	CurrentTokenHash string
	DeviceID         string
	NextToken        RefreshTokenRecord
	Now              time.Time
}

// RotateRefreshTokenResult returns the already-authorized user and family.
type RotateRefreshTokenResult struct {
	User     user.User
	FamilyID string
}

// ApplyProfileUpdateRequest updates profile fields, optionally changes the
// password hash, and optionally revokes every refresh family in one transaction.
type ApplyProfileUpdateRequest struct {
	UserID              int64
	Patch               user.ProfilePatch
	PasswordHash        *string
	UpdatedAt           time.Time
	RevokeAllSessionsAt *time.Time
}

// Repository is the authentication persistence boundary. Implementations must
// use database transactions/row locks for CreateUserWithRefreshToken,
// RotateRefreshToken, and ApplyProfileUpdate when those operations touch more
// than one row. RotateRefreshToken must serialize refreshes for one token and
// revoke the entire family when a rotated token is replayed.
type Repository interface {
	// CreateUserWithRefreshToken atomically enforces username/publicId
	// uniqueness and sets the persisted user ID on the refresh record.
	CreateUserWithRefreshToken(ctx context.Context, account user.User, refresh RefreshTokenRecord) (user.User, error)
	FindUserByNormalizedUsername(ctx context.Context, username string) (user.User, error)
	FindUserByPublicID(ctx context.Context, publicID string) (user.User, error)
	CreateRefreshToken(ctx context.Context, refresh RefreshTokenRecord) error
	RotateRefreshToken(ctx context.Context, request RotateRefreshTokenRequest) (RotateRefreshTokenResult, error)
	// RevokeRefreshFamily is idempotent when the token is already absent. A
	// present token with a mismatched user or device must not revoke anything.
	RevokeRefreshFamily(ctx context.Context, userID int64, tokenHash, deviceID string, at time.Time) error
	RevokeAllRefreshTokens(ctx context.Context, userID int64, at time.Time) error
	// ApplyProfileUpdate atomically updates the profile, optional password hash,
	// and optional refresh-token revocation.
	ApplyProfileUpdate(ctx context.Context, request ApplyProfileUpdateRequest) (user.User, error)
}
