package plan

import "errors"

var (
	// ErrInvalidActorID means the authenticated actor was not supplied.
	ErrInvalidActorID = errors.New("plan actor user id is required")
	// ErrInvalidSpaceID means no active or requested space can be resolved.
	ErrInvalidSpaceID = errors.New("plan space id is required")
	// ErrInvalidPlanID means a plan public id is missing or malformed.
	ErrInvalidPlanID = errors.New("invalid plan public id")
	// ErrInvalidWeekStart means the weekly query date is invalid.
	ErrInvalidWeekStart = errors.New("invalid week start")
	// ErrInvalidInput means plan metadata is inconsistent.
	ErrInvalidInput = errors.New("invalid plan input")
	// ErrInvalidStatus means a status is unknown or inconsistent with its dates.
	ErrInvalidStatus = errors.New("invalid plan status")
	// ErrInvalidSource means the creation source is not supported.
	ErrInvalidSource = errors.New("invalid plan source")
	// ErrInvalidTask means a daily task is malformed or outside the plan range.
	ErrInvalidTask = errors.New("invalid plan task")
	// ErrDateRangeTooLong means the plan exceeds MaxPlanRangeDays.
	ErrDateRangeTooLong = errors.New("plan date range exceeds limit")
	// ErrTooManyTasks means a plan exceeds MaxTasksPerPlan.
	ErrTooManyTasks = errors.New("too many plan tasks")

	// ErrNoActiveSpace means the actor has no active, non-deleted space.
	ErrNoActiveSpace = errors.New("no active space")
	// ErrPlanNotFound also covers cross-user and cross-space access to prevent
	// resource probing.
	ErrPlanNotFound = errors.New("plan not found")
	// ErrPlanConflict means an opaque public identifier already exists.
	ErrPlanConflict = errors.New("plan conflict")
)
