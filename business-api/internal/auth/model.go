// Package auth 实现注册、登录、刷新令牌家族轮换防重放、注销、改密与 60s Redis WS 票据签发。
package auth

import (
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/user"
)

const (
	// MinPasswordRunes 限制用户密码最小字符数。
	MinPasswordRunes = 8
	// MaxDeviceIDRunes 对齐 refresh_tokens.device_id VARCHAR(128)。
	MaxDeviceIDRunes = 128
	// MaxResourceRunes 限制 WS 票据资源标识长度。
	MaxResourceRunes  = 64
	defaultAccessTTL  = 15 * time.Minute
	defaultRefreshTTL = 30 * 24 * time.Hour
	defaultTicketTTL  = 60 * time.Second
)

// WSPurpose 标识一次性 WebSocket 票据授权的业务用途。
type WSPurpose string

const (
	// PurposeRecite 授权背诵流式音频 WebSocket。
	PurposeRecite WSPurpose = "RECITE"
	// PurposeReading 授权阅读器流式通道。
	PurposeReading WSPurpose = "READING"
	// PurposeAssistant 授权助学流式通道。
	PurposeAssistant WSPurpose = "ASSISTANT"
)

// Valid 校验 WebSocket 票据用途是否合法。
func (p WSPurpose) Valid() bool {
	return p == PurposeRecite || p == PurposeReading || p == PurposeAssistant
}

// Session 为注册、登录与刷新令牌共用的对外会话响应结构。
type Session struct {
	AccessToken          string       `json:"accessToken"`
	RefreshToken         string       `json:"refreshToken"`
	AccessTokenExpiresIn int64        `json:"accessTokenExpiresIn"`
	User                 user.Profile `json:"user"`
}

// RegisterInput 表示用户注册入参。
type RegisterInput struct {
	Username    string
	Password    string
	DisplayName string
	Grade       string
	DeviceID    string
}

// LoginInput 表示账号密码登录入参。
type LoginInput struct {
	Username string
	Password string
	DeviceID string
}

// RefreshInput 表示单设备刷新令牌轮换入参。
type RefreshInput struct {
	RefreshToken string
	DeviceID     string
}

// LogoutInput 表示注销当前设备家族入参。
type LogoutInput struct {
	RefreshToken string
	DeviceID     string
}

// UpdateProfileInput 表示资料更新与可选改密入参（改密必须校验旧密码并撤销全设备会话）。
type UpdateProfileInput struct {
	Username        *string
	DisplayName     *string
	AvatarKey       *string
	Grade           *string
	CurrentPassword *string
	NewPassword     *string
}

// WSTicketInput 表示签发 60s 一次性 WS 票据入参。
type WSTicketInput struct {
	Purpose    WSPurpose
	ResourceID string
}

// WSTicketDTO 为 WS 票据签发响应（明文仅返回一次，Redis 只存 SHA-256 哈希）。
type WSTicketDTO struct {
	Ticket    string    `json:"ticket"`
	ExpiresAt time.Time `json:"expiresAt"`
}

// RefreshToken 为 refresh_tokens 表持久化实体，绝不保存明文令牌。
type RefreshToken struct {
	ID          uint64     `db:"id"`
	UserID      uint64     `db:"user_id"`
	DeviceID    string     `db:"device_id"`
	FamilyID    string     `db:"family_id"`
	TokenHash   string     `db:"token_hash"`
	RotatedFrom *uint64    `db:"rotated_from"`
	RotatedTo   *uint64    `db:"rotated_to"`
	LastUsedAt  *time.Time `db:"last_used_at"`
	ExpiresAt   time.Time  `db:"expires_at"`
	RevokedAt   *time.Time `db:"revoked_at"`
	CreatedAt   time.Time  `db:"created_at"`
}

func normalizeDeviceID(raw string) (string, error) {
	id := strings.TrimSpace(raw)
	if id == "" || utf8.RuneCountInString(id) > MaxDeviceIDRunes {
		return "", apperr.Invalid("设备标识不合法")
	}
	return id, nil
}

func validatePassword(raw string) error {
	if utf8.RuneCountInString(raw) < MinPasswordRunes || len(raw) > 72 {
		return apperr.Invalid("密码长度须在 8 到 72 字节之间")
	}
	return nil
}
