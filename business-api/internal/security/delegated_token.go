package security

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/golang-jwt/jwt/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/config"
)

// 内部 gRPC 委托令牌作用域（与 ai-service app/auth 逐项对齐）。
const (
	ScopeAssistantPing      = "assistant:ping"
	ScopeAssistantTurn      = "assistant:execute-turn"
	ScopeCorrectText        = "assistant:correct-text"
	ScopeReportInterpret    = "report:interpret"
	ScopeRecGenerate        = "recommendation:generate"
	ScopeReaderQuickChat    = "reader:quick-chat"
	ScopeInferencePing      = "inference:ping"
	ScopeInferenceOCR       = "inference:ocr"
	ScopeInferenceASR       = "inference:asr"
	ScopeInferenceASRStream = "inference:asr-stream"
	ScopePhotoSolve         = "inference:photo-solve"
	ScopePhotoJudge         = "inference:photo-judge"
	ScopeReciteReview       = "inference:recite-review"
	ScopeToolPing           = "business-tool:ping"
	ScopeToolExecute        = "business-tool:execute"
)

type delegatedCtxKey struct{}

// DelegatedClaims 表示 Go <-> Python 双向内部 gRPC 委托 JWT 声明。
type DelegatedClaims struct {
	Issuer         string   `json:"iss"`
	Audience       string   `json:"aud"`
	Subject        string   `json:"sub"`
	Scope          string   `json:"scope"`
	UserID         string   `json:"uid,omitempty"`
	SpaceID        string   `json:"sid,omitempty"`
	ConversationID string   `json:"cid,omitempty"`
	RunID          string   `json:"rid,omitempty"`
	AllowedTools   []string `json:"allowed_tools,omitempty"`
	IssuedAt       int64    `json:"iat"`
	ExpiresAt      int64    `json:"exp"`
	RequestID      string   `json:"jti"`
}

// GetExpirationTime 实现 jwt.Claims 接口。
func (c DelegatedClaims) GetExpirationTime() (*jwt.NumericDate, error) {
	return jwt.NewNumericDate(time.Unix(c.ExpiresAt, 0).UTC()), nil
}

// GetIssuedAt 实现 jwt.Claims 接口。
func (c DelegatedClaims) GetIssuedAt() (*jwt.NumericDate, error) {
	return jwt.NewNumericDate(time.Unix(c.IssuedAt, 0).UTC()), nil
}

// GetNotBefore 实现 jwt.Claims 接口。
func (c DelegatedClaims) GetNotBefore() (*jwt.NumericDate, error) { return nil, nil }

// GetIssuer 实现 jwt.Claims 接口。
func (c DelegatedClaims) GetIssuer() (string, error) { return c.Issuer, nil }

// GetSubject 实现 jwt.Claims 接口。
func (c DelegatedClaims) GetSubject() (string, error) { return c.Subject, nil }

// GetAudience 实现 jwt.Claims 接口。
func (c DelegatedClaims) GetAudience() (jwt.ClaimStrings, error) {
	if c.Audience == "" {
		return nil, nil
	}
	return jwt.ClaimStrings{c.Audience}, nil
}

// DelegatedConfig 描述内部委托 JWT 签发与校验配置。
type DelegatedConfig struct {
	Secret    []byte
	Issuer    string
	Audience  string
	TTL       time.Duration
	ClockSkew time.Duration
	Clock     cognorautil.Clock
}

// DelegatedAuth 签发并验证服务间短期 HS256 委托 JWT。
type DelegatedAuth struct {
	secret    []byte
	issuer    string
	audience  string
	ttl       time.Duration
	clockSkew time.Duration
	clock     cognorautil.Clock
}

// NewDelegatedAuth 构造内部委托令牌签发校验器。
func NewDelegatedAuth(cfg DelegatedConfig) (*DelegatedAuth, error) {
	if len(cfg.Secret) < config.MinSigningKeyBytes {
		return nil, fmt.Errorf("internal auth secret must be at least %d bytes", config.MinSigningKeyBytes)
	}
	if cfg.TTL <= 0 {
		return nil, errors.New("delegated token TTL must be positive")
	}
	if cfg.ClockSkew < 0 {
		return nil, errors.New("clock skew must not be negative")
	}
	clk := cfg.Clock
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	return &DelegatedAuth{
		secret:    append([]byte(nil), cfg.Secret...),
		issuer:    strings.TrimSpace(cfg.Issuer),
		audience:  strings.TrimSpace(cfg.Audience),
		ttl:       cfg.TTL,
		clockSkew: cfg.ClockSkew,
		clock:     clk,
	}, nil
}

// Sign 签发一条短期内部委托 JWT，自动填充默认的 iss/aud/sub/iat/exp/jti。
func (a *DelegatedAuth) Sign(claims DelegatedClaims) (string, error) {
	now := a.clock.Now().UTC()
	if claims.Issuer == "" {
		claims.Issuer = a.issuer
	}
	if claims.Audience == "" {
		claims.Audience = a.audience
	}
	if claims.Subject == "" {
		claims.Subject = claims.Issuer
	}
	if claims.RequestID == "" {
		claims.RequestID = cognorautil.NewPrefixedID("req")
	}
	if claims.IssuedAt == 0 {
		claims.IssuedAt = now.Unix()
	}
	if claims.ExpiresAt == 0 {
		claims.ExpiresAt = now.Add(a.ttl).Unix()
	}
	tok := jwt.NewWithClaims(jwt.SigningMethodHS256, claims)
	signed, err := tok.SignedString(a.secret)
	if err != nil {
		return "", fmt.Errorf("sign delegated token: %w", err)
	}
	return signed, nil
}

// Verify 校验内部委托 JWT 的签名、签发方、受众及带时钟偏移的有效期。
func (a *DelegatedAuth) Verify(raw, wantIssuer, wantAudience string) (DelegatedClaims, error) {
	tokenStr := strings.TrimSpace(raw)
	if tokenStr == "" {
		return DelegatedClaims{}, apperr.ErrUnauthenticated
	}
	var claims DelegatedClaims
	parser := jwt.NewParser(
		jwt.WithValidMethods([]string{jwt.SigningMethodHS256.Alg()}),
		jwt.WithoutClaimsValidation(),
	)
	parsed, err := parser.ParseWithClaims(tokenStr, &claims, func(*jwt.Token) (any, error) {
		return a.secret, nil
	})
	if err != nil || !parsed.Valid {
		return DelegatedClaims{}, apperr.ErrUnauthenticated
	}
	now := a.clock.Now().UTC().Unix()
	skew := int64(a.clockSkew / time.Second)
	if claims.ExpiresAt+skew <= now || claims.IssuedAt > now+skew {
		return DelegatedClaims{}, apperr.ErrUnauthenticated
	}
	if wantIssuer != "" && claims.Issuer != wantIssuer {
		return DelegatedClaims{}, apperr.ErrUnauthenticated
	}
	if wantAudience != "" && claims.Audience != wantAudience {
		return DelegatedClaims{}, apperr.ErrUnauthenticated
	}
	return claims, nil
}

// WithDelegated 将通过鉴权的内部委托声明存入上下文。
func WithDelegated(ctx context.Context, claims DelegatedClaims) context.Context {
	return context.WithValue(ctx, delegatedCtxKey{}, claims)
}

// DelegatedFrom 从上下文读取内部委托声明。
func DelegatedFrom(ctx context.Context) (DelegatedClaims, bool) {
	if ctx == nil {
		return DelegatedClaims{}, false
	}
	claims, ok := ctx.Value(delegatedCtxKey{}).(DelegatedClaims)
	return claims, ok
}
