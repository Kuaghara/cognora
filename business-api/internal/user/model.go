// Package user 定义用户基础域模型、资料更新与持久化访问边界。
package user

import (
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

const (
	// MaxUsernameRunes 限制规范化用户名的最大字符数。
	MaxUsernameRunes = 64
	// MaxDisplayRunes 限制用户昵称的最大字符数。
	MaxDisplayRunes = 64
	// MaxAvatarRunes 限制头像标识的最大字符数。
	MaxAvatarRunes = 64
	// MaxGradeRunes 限制年级或备考阶段说明的最大字符数。
	MaxGradeRunes = 32
	// DefaultAvatarKey 为新建用户的默认头像键。
	DefaultAvatarKey = "book"
)

// User 为内部用户聚合根；内部自增 ID 严禁暴露给外部 API 或令牌声明。
type User struct {
	ID           uint64    `db:"id"`
	PublicID     string    `db:"public_id"`
	Username     string    `db:"username"`
	PasswordHash string    `db:"password_hash"`
	DisplayName  string    `db:"display_name"`
	AvatarKey    string    `db:"avatar_key"`
	Grade        string    `db:"grade"`
	IsDeleted    bool      `db:"is_deleted"`
	CreatedAt    time.Time `db:"created_at"`
	UpdatedAt    time.Time `db:"updated_at"`
}

// Profile 是对外唯一允许暴露的用户资料视图，不含内部 ID 与密码哈希。
type Profile struct {
	PublicID    string `json:"publicId"`
	Username    string `json:"username"`
	DisplayName string `json:"displayName"`
	AvatarKey   string `json:"avatarKey"`
	Grade       string `json:"grade"`
}

// Patch 表示可选的资料增量更新字段；nil 表示保持原值不变。
type Patch struct {
	Username    *string
	DisplayName *string
	AvatarKey   *string
	Grade       *string
}

// ToProfile 剥离内部数据库主键与凭据，构造对外资料视图。
func (u User) ToProfile() Profile {
	return Profile{
		PublicID:    u.PublicID,
		Username:    u.Username,
		DisplayName: u.DisplayName,
		AvatarKey:   u.AvatarKey,
		Grade:       u.Grade,
	}
}

// NormalizeUsername 去除首尾空白并统一转为小写，确保登录与唯一性检查一致。
func NormalizeUsername(raw string) string {
	return strings.ToLower(strings.TrimSpace(raw))
}

// ValidateUsername 校验已规范化用户名的长度与字符安全性。
func ValidateUsername(name string) error {
	if name == "" || utf8.RuneCountInString(name) > MaxUsernameRunes {
		return apperr.Invalid("用户名长度须在 1 到 64 个字符之间")
	}
	for _, r := range name {
		if unicode.IsControl(r) {
			return apperr.Invalid("用户名不能包含控制字符")
		}
	}
	return nil
}

// NormalizePatch 清洗并校验资料增量更新入参。
func NormalizePatch(in Patch) (Patch, error) {
	if in.Username == nil && in.DisplayName == nil && in.AvatarKey == nil && in.Grade == nil {
		return Patch{}, apperr.Invalid("至少需要提供一个待更新的资料字段")
	}
	var out Patch
	if in.Username != nil {
		u := NormalizeUsername(*in.Username)
		if err := ValidateUsername(u); err != nil {
			return Patch{}, err
		}
		out.Username = &u
	}
	if in.DisplayName != nil {
		d := strings.TrimSpace(*in.DisplayName)
		if utf8.RuneCountInString(d) > MaxDisplayRunes {
			return Patch{}, apperr.Invalid("昵称不能超过 64 个字符")
		}
		out.DisplayName = &d
	}
	if in.AvatarKey != nil {
		a := strings.TrimSpace(*in.AvatarKey)
		if a == "" {
			a = DefaultAvatarKey
		}
		if utf8.RuneCountInString(a) > MaxAvatarRunes {
			return Patch{}, apperr.Invalid("头像标识不能超过 64 个字符")
		}
		out.AvatarKey = &a
	}
	if in.Grade != nil {
		g := strings.TrimSpace(*in.Grade)
		if utf8.RuneCountInString(g) > MaxGradeRunes {
			return Patch{}, apperr.Invalid("年级不能超过 32 个字符")
		}
		out.Grade = &g
	}
	return out, nil
}
