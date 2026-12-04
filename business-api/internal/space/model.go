// Package space 定义学习空间、教育模板、助教人设、工作区配置、小功能数据与精选资料域。
package space

import (
	"encoding/json"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

const (
	// MaxSecondaryFeatures 限制单个学习空间可启用的副功能数量上限。
	MaxSecondaryFeatures = 24
	// MaxFeatureEntries 限制单个空间 P2 小功能数据槽的最大条目数。
	MaxFeatureEntries = 50
	// MaxNameRunes 限制学习空间名称字符上限（对应 VARCHAR(128)）。
	MaxNameRunes = 128
	// MaxGoalRunes 限制学习目标字符上限（对应 VARCHAR(255)）。
	MaxGoalRunes = 255
	// MaxDescRunes 限制空间描述字符上限（对应 VARCHAR(500)）。
	MaxDescRunes = 500
	// MaxPersonaName 限制助教名称字符上限（对应 VARCHAR(64)）。
	MaxPersonaName = 64
	// MaxAvatarRunes 限制助教头像键字符上限（对应 VARCHAR(64)）。
	MaxAvatarRunes = 64
	// MaxBioRunes 限制助教简介字符上限（对应 VARCHAR(500)）。
	MaxBioRunes = 500
	// DefaultAssistantName 为新建空间默认助教名称。
	DefaultAssistantName = "知间助教"
	// DefaultAssistantAvatar 为默认助教头像键。
	DefaultAssistantAvatar = "coach"
)

// Space 表示用户归属的学习空间实体。
type Space struct {
	ID           uint64     `db:"id"`
	PublicID     string     `db:"public_id"`
	UserID       uint64     `db:"user_id"`
	UserPublicID string     `db:"-"`
	Name         string     `db:"name"`
	TemplateType string     `db:"template_type"`
	Goal         string     `db:"goal"`
	TargetDate   *time.Time `db:"target_date"`
	Description  string     `db:"description"`
	IsActive     bool       `db:"is_active"`
	IsDeleted    bool       `db:"is_deleted"`
	CreatedAt    time.Time  `db:"created_at"`
	UpdatedAt    time.Time  `db:"updated_at"`
}

// ResolvedSpace 为供下游领域、tool 与 assistant 消费的空间归属解析结果。
type ResolvedSpace struct {
	UserID        uint64
	SpaceID       uint64
	UserPublicID  string
	SpacePublicID string
	Name          string
	TemplateType  string
	Goal          string
	TargetDate    *time.Time
	IsActive      bool
}

// AssistantPersona 表示学习空间专属的助教人设配置。
type AssistantPersona struct {
	UserID        uint64    `db:"user_id"`
	SpaceID       uint64    `db:"space_id"`
	AssistantName string    `db:"assistant_name"`
	AvatarKey     string    `db:"avatar_key"`
	Bio           string    `db:"bio"`
	UpdatedAt     time.Time `db:"updated_at"`
}

// WorkspaceConfig 表示空间工作区主/副功能配置。
type WorkspaceConfig struct {
	PrimaryFeatures   []string
	SecondaryFeatures []string
	UpdatedAt         time.Time
}

// FeatureData 表示 P2 透传小功能 JSON 存储条目。
type FeatureData struct {
	FeatureCode string
	Payload     json.RawMessage
	UpdatedAt   time.Time
}

// CuratedItem 表示空间精选学习资料条目。
type CuratedItem struct {
	ID           string
	SpacePublic  string
	TemplateType string
	Category     string
	Title        string
	Summary      string
	Content      string
	Tags         []string
	SortOrder    int
	UpdatedAt    time.Time
}

// TemplateInfo 描述服务端公开的教育模板目录项。
type TemplateInfo struct {
	Category                 string   `json:"category"`
	TemplateType             string   `json:"templateType"`
	Name                     string   `json:"name"`
	DefaultName              string   `json:"defaultName"`
	DefaultSecondaryFeatures []string `json:"defaultSecondaryFeatures"`
}

// CreateInput 为创建并激活学习空间的入参。
type CreateInput struct {
	Name         string
	Description  string
	Goal         string
	TemplateType string
	TargetDate   *time.Time
}

// UpdateInput 为增量更新学习空间的入参；ClearTargetDate 显式清空考试倒计时。
type UpdateInput struct {
	Name            *string
	Description     *string
	Goal            *string
	TemplateType    *string
	TargetDate      *time.Time
	ClearTargetDate bool
}

// PersonaInput 为更新助教人设的入参。
type PersonaInput struct {
	AssistantName string
	AvatarKey     string
	Bio           string
}

func normalizeDate(val *time.Time) *time.Time {
	if val == nil || val.IsZero() {
		return nil
	}
	d := time.Date(val.Year(), val.Month(), val.Day(), 0, 0, 0, 0, time.UTC)
	return &d
}

func validateSpaceFields(name, goal, desc string) error {
	if utf8.RuneCountInString(name) > MaxNameRunes {
		return apperr.Invalid("空间名称不能超过 128 个字符")
	}
	if utf8.RuneCountInString(goal) > MaxGoalRunes {
		return apperr.Invalid("学习目标不能超过 255 个字符")
	}
	if utf8.RuneCountInString(desc) > MaxDescRunes {
		return apperr.Invalid("空间描述不能超过 500 个字符")
	}
	return nil
}

func applySpaceUpdate(sp *Space, in UpdateInput, now time.Time) error {
	if in.Name != nil && strings.TrimSpace(*in.Name) != "" {
		sp.Name = strings.TrimSpace(*in.Name)
	}
	if in.Description != nil {
		sp.Description = strings.TrimSpace(*in.Description)
	}
	if in.Goal != nil {
		sp.Goal = strings.TrimSpace(*in.Goal)
	}
	if in.TemplateType != nil {
		sp.TemplateType = NormalizeTemplate(*in.TemplateType, sp.Name)
	}
	if in.ClearTargetDate {
		sp.TargetDate = nil
	} else if in.TargetDate != nil {
		sp.TargetDate = normalizeDate(in.TargetDate)
	}
	if err := validateSpaceFields(sp.Name, sp.Goal, sp.Description); err != nil {
		return err
	}
	sp.UpdatedAt = now
	return nil
}
