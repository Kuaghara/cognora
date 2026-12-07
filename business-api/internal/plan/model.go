// Package plan 实现学习计划与每日任务的周查询、单事务批量写入与审批复用逻辑。
package plan

import "time"

const (
	// MaxPlanRangeDays 限制非长期及 AI 草案计划的最大覆盖天数（含首尾共 30 天）。
	MaxPlanRangeDays = 30
	// MaxTasksPerPlan 限制单个学习计划下可挂载的任务数上限。
	MaxTasksPerPlan = 100
	// MaxTitleRunes 限制计划与任务标题字符上限（对应 VARCHAR(200)）。
	MaxTitleRunes = 200
	// MaxDescRunes 限制计划说明字符上限（对应 VARCHAR(2000)）。
	MaxDescRunes = 2000
	// MaxTypeRunes 限制计划与任务类型字符上限（对应 VARCHAR(32)）。
	MaxTypeRunes = 32
	// MaxNoteRunes 限制任务备注字符上限（对应 VARCHAR(1000)）。
	MaxNoteRunes = 1000
	// DefaultTaskType 为未显式指定类型时的默认任务分类。
	DefaultTaskType = "STUDY"
)

// Status 表示计划与任务的生命周期状态枚举。
type Status string

const (
	// StatusPending 表示尚未开始。
	StatusPending Status = "PENDING"
	// StatusInProgress 表示进行中。
	StatusInProgress Status = "IN_PROGRESS"
	// StatusCompleted 表示已完成。
	StatusCompleted Status = "COMPLETED"
	// StatusOverdue 表示已逾期。
	StatusOverdue Status = "OVERDUE"
)

// Valid 校验状态枚举值是否合法。
func (s Status) Valid() bool {
	return s == StatusPending || s == StatusInProgress || s == StatusCompleted || s == StatusOverdue
}

// Source 标识计划创建来源。
type Source string

const (
	// SourceManual 表示用户手工创建。
	SourceManual Source = "MANUAL"
	// SourceAI 表示经助学团草案审批后由 Go 单事务创建。
	SourceAI Source = "AI"
)

// Valid 校验来源枚举值是否合法。
func (s Source) Valid() bool {
	return s == SourceManual || s == SourceAI
}

// QueryRange 指定 plan_query 工具的日期范围预设。
type QueryRange string

const (
	// RangeThisWeek 查询 CST 今天起 7 天内。
	RangeThisWeek QueryRange = "THIS_WEEK"
	// RangeLast7Days 查询 CST 近 7 天内。
	RangeLast7Days QueryRange = "LAST_7_DAYS"
	// RangeAll 查询当前激活空间全部未删除计划。
	RangeAll QueryRange = "ALL"
)

// Valid 校验查询范围预设是否合法。
func (r QueryRange) Valid() bool {
	return r == "" || r == RangeThisWeek || r == RangeLast7Days || r == RangeAll
}

// Plan 表示学习计划聚合实体。
type Plan struct {
	ID            uint64
	PublicID      string
	UserID        uint64
	SpaceID       uint64
	UserPublicID  string
	SpacePublicID string
	Title         string
	Description   string
	PlanType      string
	StartDate     time.Time
	EndDate       time.Time
	Status        Status
	Source        Source
	IsLongTerm    bool
	Tasks         []Task
	IsDeleted     bool
	CreatedAt     time.Time
	UpdatedAt     time.Time
}

// Task 表示隶属于某个学习计划的单条每日任务（兼顾旧客户端与 docs/03 契约字段）。
type Task struct {
	ID              uint64
	PublicID        string
	PlanID          uint64
	PlanPublicID    string
	UserID          uint64
	SpaceID         uint64
	Title           string
	Date            time.Time
	StartTime       string
	EndTime         string
	DurationMinutes *int
	Type            string
	Note            string
	Status          Status
	IsCompleted     bool
	PlanStatus      Status
	IsDeleted       bool
	CreatedAt       time.Time
	UpdatedAt       time.Time
}

// TaskInput 表示新建或整批替换任务时的入参。
type TaskInput struct {
	PublicID        string
	Title           string
	Date            time.Time
	StartTime       string
	EndTime         string
	DurationMinutes *int
	Type            string
	Note            string
	Status          Status
	IsCompleted     bool
}

// CreateInput 表示创建学习计划（含子任务）的入参。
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

// UpdateInput 表示 PATCH 增量更新学习计划入参；nil 指针保持原值不变。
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

// QueryFilter 控制 plan_query 工具与列表查询筛选条件。
type QueryFilter struct {
	Range    QueryRange
	Statuses []Status
	Limit    int
}

// WeekView 表示 GET /api/plans/week 的周计划视图。
type WeekView struct {
	WeekStart time.Time
	WeekEnd   time.Time
	Tasks     []Task
}

// DeletePreview 表示高风险审批 plan_delete_preview 的影响摘要。
type DeletePreview struct {
	PlanPublicID string
	Title        string
	StartDate    time.Time
	EndDate      time.Time
	TaskCount    int
}
