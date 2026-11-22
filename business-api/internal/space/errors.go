package space

import "errors"

var (
	// ErrInvalidActorID means the authenticated actor was not supplied.
	ErrInvalidActorID = errors.New("actor user id is required")
	// ErrInvalidSpaceID means a space identifier was not supplied.
	ErrInvalidSpaceID = errors.New("space id is required")
	// ErrInvalidSpaceInput means a create or update payload is inconsistent.
	ErrInvalidSpaceInput = errors.New("invalid space input")
	// ErrInvalidTemplate means a template could not be normalized.
	ErrInvalidTemplate = errors.New("invalid space template")
	// ErrInvalidAssistantPersona means an assistant persona payload is invalid.
	ErrInvalidAssistantPersona = errors.New("invalid assistant persona")
	// ErrInvalidFeatureCode means a feature code is not in the server allowlist.
	ErrInvalidFeatureCode = errors.New("invalid feature code")
	// ErrInvalidFeaturePayload means feature data is not a non-empty JSON value.
	ErrInvalidFeaturePayload = errors.New("invalid feature payload")
	// ErrTooManyFeatures means a workspace configuration exceeds the feature limit.
	ErrTooManyFeatures = errors.New("too many features")
	// ErrFeatureLimitExceeded means one space has too many feature-data entries.
	ErrFeatureLimitExceeded = errors.New("feature data limit exceeded")

	// ErrSpaceNotFound also covers resources owned by a different user. Keeping
	// this indistinguishable from absence prevents cross-user resource probing.
	ErrSpaceNotFound = errors.New("space not found")
	// ErrNoActiveSpace means the actor has no active, non-deleted space.
	ErrNoActiveSpace = errors.New("no active space")
	// ErrSpaceConflict means a generated space identifier already exists.
	ErrSpaceConflict = errors.New("space conflict")
	// ErrAssistantPersonaNotFound means the space has no stored custom persona.
	ErrAssistantPersonaNotFound = errors.New("assistant persona not found")
	// ErrWorkspaceConfigNotFound means the space has no stored workspace config.
	ErrWorkspaceConfigNotFound = errors.New("workspace config not found")
	// ErrFeatureDataNotFound means the requested feature data does not exist.
	ErrFeatureDataNotFound = errors.New("feature data not found")
)
