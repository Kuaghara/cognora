// Package plan implements user- and space-scoped study plans and weekly tasks.
package plan

import "time"

const (
	// StatusPending means the plan has not started.
	StatusPending Status = "PENDING"
	// StatusInProgress means the plan is currently active.
	StatusInProgress Status = "IN_PROGRESS"
	// StatusCompleted means the plan is finished.
	StatusCompleted Status = "COMPLETED"
	// StatusOverdue means the plan end date has passed without completion.
	StatusOverdue Status = "OVERDUE"
)

const (
	// SourceManual identifies plans created directly by a user.
	SourceManual Source = "MANUAL"
	// SourceAI identifies plans drafted or changed through the AI harness.
	SourceAI Source = "AI"
)

const (
	// MaxPlanRangeDays limits one plan to thirty inclusive calendar days.
	MaxPlanRangeDays = 30
	// MaxTasksPerPlan bounds the number of persisted daily tasks.
	MaxTasksPerPlan = 100
)

// Status is the stored lifecycle state of a study plan.
type Status string

// Source records which actor initiated plan creation.
type Source string

// Plan is the plan aggregate. UserID and SpaceID are public identifiers; the
// numeric database identifiers never leave the repository.
type Plan struct {
	PublicID    string
	UserID      string
	SpaceID     string
	Title       string
	Description string
	PlanType    string
	StartDate   time.Time
	EndDate     time.Time
	Status      Status
	Source      Source
	IsLongTerm  bool
	Tasks       []Task
	IsDeleted   bool
	CreatedAt   time.Time
	UpdatedAt   time.Time
}

// Task is one dated task belonging to a plan.
type Task struct {
	PublicID     string
	PlanPublicID string
	Title        string
	Date         time.Time
	StartTime    string
	EndTime      string
	Type         string
	Note         string
	IsCompleted  bool
	PlanStatus   Status
}

// CreateInput contains user-controlled fields for a new plan. Ownership and
// the active space are resolved from the authenticated actor by the service.
type CreateInput struct {
	Title       string
	Description string
	PlanType    string
	StartDate   time.Time
	EndDate     time.Time
	Status      Status
	Source      Source
	IsLongTerm  bool
	Tasks       []TaskInput
}

// TaskInput is a replace-style task payload. PublicID is accepted on update so
// callers may preserve stable task identifiers when the repository supports it.
type TaskInput struct {
	PublicID    string
	Title       string
	Date        time.Time
	StartTime   string
	EndTime     string
	Type        string
	Note        string
	IsCompleted bool
}

// UpdateInput is a partial patch. Nil pointer fields are left unchanged.
type UpdateInput struct {
	Title       *string
	Description *string
	PlanType    *string
	StartDate   *time.Time
	EndDate     *time.Time
	Status      *Status
	IsLongTerm  *bool
	Tasks       *[]TaskInput
}

// WeekView is the object returned by the weekly endpoint.
type WeekView struct {
	WeekStart time.Time
	WeekEnd   time.Time
	Tasks     []Task
}
