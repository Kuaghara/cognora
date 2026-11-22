package security

import (
	"crypto/rand"
	"encoding/base64"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/golang-jwt/jwt/v5"
)

const (
	// DefaultAccessTokenTTL is the approved access token lifetime.
	DefaultAccessTokenTTL = 15 * time.Minute
	// MinimumJWTSecretBytes is the minimum HMAC-SHA256 key size.
	MinimumJWTSecretBytes = 32
	accessTokenIDBytes    = 16
)

var (
	// ErrInvalidAccessToken means an access token failed structural,
	// cryptographic, temporal, issuer, audience, or claim validation.
	ErrInvalidAccessToken = errors.New("invalid access token")
)

// AccessTokenConfig configures access token issuance and validation.
type AccessTokenConfig struct {
	Secret   []byte
	Issuer   string
	Audience string
	TTL      time.Duration
}

// AccessTokenClaims is the authenticated identity carried by an access token.
type AccessTokenClaims struct {
	UserPublicID string `json:"userPublicId"`
	Username     string `json:"username"`
	jwt.RegisteredClaims
}

// IssuedAccessToken is the serialized token and its expiration time.
type IssuedAccessToken struct {
	Token     string
	ExpiresAt time.Time
}

// AccessTokenService issues and validates HS256 access tokens.
type AccessTokenService struct {
	secret   []byte
	issuer   string
	audience string
	ttl      time.Duration
	clock    Clock
}

// NewAccessTokenService validates configuration and creates a token service.
func NewAccessTokenService(config AccessTokenConfig, clock Clock) (*AccessTokenService, error) {
	if len(config.Secret) < MinimumJWTSecretBytes {
		return nil, fmt.Errorf("jwt secret must contain at least %d bytes", MinimumJWTSecretBytes)
	}
	if strings.TrimSpace(config.Issuer) == "" {
		return nil, errors.New("jwt issuer is required")
	}
	if strings.TrimSpace(config.Audience) == "" {
		return nil, errors.New("jwt audience is required")
	}
	if config.TTL <= 0 {
		return nil, errors.New("jwt ttl must be positive")
	}

	return &AccessTokenService{
		secret:   append([]byte(nil), config.Secret...),
		issuer:   strings.TrimSpace(config.Issuer),
		audience: strings.TrimSpace(config.Audience),
		ttl:      config.TTL,
		clock:    clockOrDefault(clock),
	}, nil
}

// IssueAccessToken creates a signed access token for the supplied identity.
func (s *AccessTokenService) IssueAccessToken(userPublicID, username string) (IssuedAccessToken, error) {
	userPublicID = strings.TrimSpace(userPublicID)
	username = strings.TrimSpace(username)
	if userPublicID == "" {
		return IssuedAccessToken{}, errors.New("user public id is required")
	}
	if username == "" {
		return IssuedAccessToken{}, errors.New("username is required")
	}

	now := s.clock.Now()
	expiresAt := now.Add(s.ttl)
	jti, err := randomURLToken(accessTokenIDBytes)
	if err != nil {
		return IssuedAccessToken{}, fmt.Errorf("generate access token id: %w", err)
	}

	claims := AccessTokenClaims{
		UserPublicID: userPublicID,
		Username:     username,
		RegisteredClaims: jwt.RegisteredClaims{
			Issuer:    s.issuer,
			Subject:   userPublicID,
			Audience:  jwt.ClaimStrings{s.audience},
			ExpiresAt: jwt.NewNumericDate(expiresAt),
			IssuedAt:  jwt.NewNumericDate(now),
			ID:        jti,
		},
	}

	token := jwt.NewWithClaims(jwt.SigningMethodHS256, claims)
	signed, err := token.SignedString(s.secret)
	if err != nil {
		return IssuedAccessToken{}, fmt.Errorf("sign access token: %w", err)
	}

	return IssuedAccessToken{Token: signed, ExpiresAt: expiresAt}, nil
}

// VerifyAccessToken validates signature, algorithm, expiration, issuer,
// audience, issued-at, jti, and required identity claims.
func (s *AccessTokenService) VerifyAccessToken(raw string) (AccessTokenClaims, error) {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return AccessTokenClaims{}, fmt.Errorf("%w: token is empty", ErrInvalidAccessToken)
	}

	parser := jwt.NewParser(
		jwt.WithValidMethods([]string{jwt.SigningMethodHS256.Alg()}),
		jwt.WithIssuer(s.issuer),
		jwt.WithAudience(s.audience),
		jwt.WithExpirationRequired(),
		jwt.WithIssuedAt(),
		jwt.WithTimeFunc(s.clock.Now),
	)

	var claims AccessTokenClaims
	token, err := parser.ParseWithClaims(raw, &claims, func(token *jwt.Token) (any, error) {
		if token.Method != jwt.SigningMethodHS256 {
			return nil, fmt.Errorf("unexpected signing method %q", token.Method.Alg())
		}
		return s.secret, nil
	})
	if err != nil {
		return AccessTokenClaims{}, fmt.Errorf("%w: %v", ErrInvalidAccessToken, err)
	}
	if token == nil || !token.Valid {
		return AccessTokenClaims{}, fmt.Errorf("%w: token is not valid", ErrInvalidAccessToken)
	}
	if strings.TrimSpace(claims.UserPublicID) == "" ||
		strings.TrimSpace(claims.Username) == "" ||
		strings.TrimSpace(claims.Subject) == "" ||
		strings.TrimSpace(claims.ID) == "" ||
		claims.IssuedAt == nil ||
		claims.ExpiresAt == nil {
		return AccessTokenClaims{}, fmt.Errorf("%w: required claim is missing", ErrInvalidAccessToken)
	}
	if claims.Subject != claims.UserPublicID {
		return AccessTokenClaims{}, fmt.Errorf("%w: subject does not match user public id", ErrInvalidAccessToken)
	}

	return claims, nil
}

func randomURLToken(size int) (string, error) {
	randomBytes := make([]byte, size)
	if _, err := rand.Read(randomBytes); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(randomBytes), nil
}
