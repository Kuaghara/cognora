package security

import (
	"crypto/rand"
	"encoding/base64"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/golang-jwt/jwt/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/config"
)

const (
	accessTokenIssuer  = "cognora-business-api"
	refreshRandomBytes = 32
)

// AccessClaims 表示已验证的用户无状态访问令牌载荷。
type AccessClaims struct {
	UserID    string
	TokenID   string
	IssuedAt  time.Time
	ExpiresAt time.Time
}

// AccessVerifier 抽象用户访问令牌验证接口，便于 HTTP 中间件单测替换。
type AccessVerifier interface {
	VerifyAccess(raw string) (AccessClaims, error)
}

// AccessSigner 签发并校验用户 HS256 访问 JWT。
type AccessSigner struct {
	secret []byte
	ttl    time.Duration
	clock  cognorautil.Clock
}

var _ AccessVerifier = (*AccessSigner)(nil)

// NewAccessSigner 创建用户访问令牌签发校验器，密钥不足 32 字节时快速失败。
func NewAccessSigner(
	secret []byte,
	ttl time.Duration,
	clock cognorautil.Clock,
) (*AccessSigner, error) {
	if len(secret) < config.MinSigningKeyBytes {
		return nil, fmt.Errorf("jwt secret must be at least %d bytes", config.MinSigningKeyBytes)
	}
	if ttl <= 0 {
		return nil, errors.New("access token TTL must be positive")
	}
	if clock == nil {
		clock = cognorautil.RealClock{}
	}
	copied := append([]byte(nil), secret...)
	return &AccessSigner{secret: copied, ttl: ttl, clock: clock}, nil
}

// SignAccess 为指定用户 publicId 签发短期访问 JWT。
func (s *AccessSigner) SignAccess(userID string) (string, error) {
	uid := strings.TrimSpace(userID)
	if uid == "" {
		return "", apperr.Invalid("userID is required")
	}
	now := s.clock.Now().UTC()
	claims := jwt.RegisteredClaims{
		Issuer:    accessTokenIssuer,
		Subject:   uid,
		ID:        cognorautil.NewPublicID(),
		IssuedAt:  jwt.NewNumericDate(now),
		ExpiresAt: jwt.NewNumericDate(now.Add(s.ttl)),
	}
	tok := jwt.NewWithClaims(jwt.SigningMethodHS256, claims)
	signed, err := tok.SignedString(s.secret)
	if err != nil {
		return "", fmt.Errorf("sign access token: %w", err)
	}
	return signed, nil
}

// VerifyAccess 严格校验 HS256 签名、签发方与有效期，失败统一返回 4010。
func (s *AccessSigner) VerifyAccess(raw string) (AccessClaims, error) {
	tokenStr := strings.TrimSpace(raw)
	if tokenStr == "" {
		return AccessClaims{}, apperr.ErrUnauthenticated
	}
	var claims jwt.RegisteredClaims
	parser := jwt.NewParser(
		jwt.WithValidMethods([]string{jwt.SigningMethodHS256.Alg()}),
		jwt.WithIssuer(accessTokenIssuer),
		jwt.WithTimeFunc(s.clock.Now),
	)
	parsed, err := parser.ParseWithClaims(tokenStr, &claims, func(*jwt.Token) (any, error) {
		return s.secret, nil
	})
	if err != nil || !parsed.Valid || strings.TrimSpace(claims.Subject) == "" {
		return AccessClaims{}, apperr.ErrUnauthenticated
	}
	var iat, exp time.Time
	if claims.IssuedAt != nil {
		iat = claims.IssuedAt.UTC()
	}
	if claims.ExpiresAt != nil {
		exp = claims.ExpiresAt.UTC()
	}
	return AccessClaims{
		UserID:    claims.Subject,
		TokenID:   claims.ID,
		IssuedAt:  iat,
		ExpiresAt: exp,
	}, nil
}

// GenerateRefreshToken 生成高熵明文刷新令牌及其落库 SHA-256 哈希。
func GenerateRefreshToken() (string, string, error) {
	buf := make([]byte, refreshRandomBytes)
	if _, err := rand.Read(buf); err != nil {
		return "", "", fmt.Errorf("generate refresh token: %w", err)
	}
	raw := base64.RawURLEncoding.EncodeToString(buf)
	return raw, cognorautil.SHA256Hex(raw), nil
}
