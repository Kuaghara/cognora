package space

import (
	"encoding/json"
	"time"
)

const (
	// MaxSecondaryFeatures is the maximum number of secondary feature codes
	// stored for one workspace.
	MaxSecondaryFeatures = 24
	// MaxFeatureDataEntries is the maximum number of feature-data records
	// stored for one user and space.
	MaxFeatureDataEntries = 24
	// DefaultAssistantName is returned when a space has no custom persona.
	DefaultAssistantName = "知"
)

// Space is the learning-space domain object. ID is the opaque public identifier
// used by the service and API; numeric database IDs stay inside repositories.
// UserID is always taken from the authenticated actor.
type Space struct {
	ID           string
	UserID       string
	Name         string
	Description  string
	Goal         string
	TemplateType string
	TargetDate   *time.Time
	IsActive     bool
	IsDeleted    bool
	CreatedAt    time.Time
	UpdatedAt    time.Time
}

// CreateSpaceInput contains the user-controlled fields for a new space.
// Ownership is deliberately not part of the input.
type CreateSpaceInput struct {
	Name         string
	Description  string
	Goal         string
	TemplateType string
	TargetDate   *time.Time
}

// UpdateSpaceInput is a partial patch. TargetDate and ClearTargetDate are
// mutually exclusive.
type UpdateSpaceInput struct {
	Name            *string
	Description     *string
	Goal            *string
	TemplateType    *string
	TargetDate      *time.Time
	ClearTargetDate bool
}

// AssistantPersona is the space-scoped AI assistant identity.
type AssistantPersona struct {
	UserID        string
	SpaceID       string
	AssistantName string
	AvatarKey     string
	Bio           string
	UpdatedAt     time.Time
}

// UpdateAssistantPersonaInput replaces the editable persona fields.
type UpdateAssistantPersonaInput struct {
	AssistantName string
	AvatarKey     string
	Bio           string
}

// WorkspaceConfig stores the space's enabled secondary features.
type WorkspaceConfig struct {
	UserID            string
	SpaceID           string
	SecondaryFeatures []string
	UpdatedAt         time.Time
}

// FeatureData is the generic JSON persistence record used by small features.
type FeatureData struct {
	UserID      string
	SpaceID     string
	FeatureCode string
	Payload     json.RawMessage
	UpdatedAt   time.Time
}

// CuratedContent is administrator-authored content scoped to one space.
type CuratedContent struct {
	ID        string
	SpaceID   string
	Category  string
	Title     string
	Summary   string
	Content   string
	Tags      []string
	SortOrder int
	UpdatedAt time.Time
}
