// Package planfake 提供线程安全的学习计划内存存储替身，仅用于单元测试。
package planfake

import (
	"context"
	"slices"
	"sort"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
)

var _ plan.Repository = (*Repo)(nil)

// Repo 模拟 study_plans 与 plan_tasks 存储及软删除查询逻辑。
type Repo struct {
	mu         sync.Mutex
	nextPlanID uint64
	nextTaskID uint64
	plans      map[uint64]plan.Plan
	tasks      map[uint64]plan.Task
	InsertErr  error
}

// New 创建空学习计划内存存储替身。
func New() *Repo {
	return &Repo{
		nextPlanID: 1,
		nextTaskID: 1,
		plans:      make(map[uint64]plan.Plan),
		tasks:      make(map[uint64]plan.Task),
	}
}

// CreatePlan 插入计划主记录。
func (r *Repo) CreatePlan(_ context.Context, item plan.Plan) (plan.Plan, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	item.ID = r.nextPlanID
	r.nextPlanID++
	item.Tasks = nil
	r.plans[item.ID] = item
	return item, nil
}

// InsertTasksBatch 批量写入子任务，并按 uk_task_public_id 强制全局 public_id 唯一（含软删行）。
func (r *Repo) InsertTasksBatch(_ context.Context, tasks []plan.Task) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.InsertErr != nil {
		return r.InsertErr
	}
	seen := make(map[string]struct{}, len(r.tasks)+len(tasks))
	for _, existing := range r.tasks {
		seen[existing.PublicID] = struct{}{}
	}
	for _, tk := range tasks {
		if _, dup := seen[tk.PublicID]; dup {
			return apperr.ErrDuplicate
		}
		seen[tk.PublicID] = struct{}{}
	}
	for _, tk := range tasks {
		tk.ID = r.nextTaskID
		r.nextTaskID++
		r.tasks[tk.ID] = tk
	}
	return nil
}

// GetPlan 按归属用户、空间与 publicId 读取计划及其活跃子任务。
func (r *Repo) GetPlan(
	_ context.Context,
	userID, spaceID uint64,
	publicID string,
) (plan.Plan, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for _, p := range r.plans {
		if p.UserID == userID && p.SpaceID == spaceID && p.PublicID == publicID && !p.IsDeleted {
			p.Tasks = r.tasksForPlanLocked(p)
			return p, nil
		}
	}
	return plan.Plan{}, apperr.ErrNotFound
}

// ListWeekTasks 返回指定日期范围内的全部有效任务。
func (r *Repo) ListWeekTasks(
	_ context.Context,
	userID, spaceID uint64,
	start, end time.Time,
) ([]plan.Task, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := make([]plan.Task, 0)
	for _, tk := range r.tasks {
		if tk.UserID != userID || tk.SpaceID != spaceID || tk.IsDeleted {
			continue
		}
		parent, ok := r.plans[tk.PlanID]
		if !ok || parent.IsDeleted {
			continue
		}
		if tk.Date.Before(start) || tk.Date.After(end) {
			continue
		}
		tk.PlanPublicID = parent.PublicID
		tk.PlanStatus = parent.Status
		out = append(out, tk)
	}
	sortTasks(out)
	return out, nil
}

// QueryPlans 按可选时间区间与状态筛选计划列表。
func (r *Repo) QueryPlans(
	_ context.Context,
	userID, spaceID uint64,
	start, end *time.Time,
	statuses []plan.Status,
	limit int,
) ([]plan.Plan, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	out := make([]plan.Plan, 0)
	for _, p := range r.plans {
		if p.UserID != userID || p.SpaceID != spaceID || p.IsDeleted {
			continue
		}
		if start != nil && end != nil && (p.StartDate.After(*end) || p.EndDate.Before(*start)) {
			continue
		}
		if len(statuses) > 0 && !slices.Contains(statuses, p.Status) {
			continue
		}
		p.Tasks = r.tasksForPlanLocked(p)
		out = append(out, p)
	}
	sort.Slice(out, func(i, j int) bool {
		if !out[i].StartDate.Equal(out[j].StartDate) {
			return out[i].StartDate.Before(out[j].StartDate)
		}
		return out[i].ID < out[j].ID
	})
	if len(out) > limit {
		out = out[:limit]
	}
	return out, nil
}

// UpdatePlan 更新计划主字段。
func (r *Repo) UpdatePlan(_ context.Context, item plan.Plan) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	cur, ok := r.plans[item.ID]
	if !ok || cur.UserID != item.UserID || cur.SpaceID != item.SpaceID || cur.IsDeleted {
		return apperr.ErrNotFound
	}
	item.Tasks = nil
	r.plans[item.ID] = item
	return nil
}

// SoftDeletePlanTasks 软删除指定计划下的全部子任务。
func (r *Repo) SoftDeletePlanTasks(_ context.Context, userID, spaceID, planID uint64, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	for id, tk := range r.tasks {
		if tk.UserID == userID && tk.SpaceID == spaceID && tk.PlanID == planID && !tk.IsDeleted {
			tk.IsDeleted = true
			tk.UpdatedAt = at
			r.tasks[id] = tk
		}
	}
	return nil
}

// SoftDeletePlan 软删除学习计划。
func (r *Repo) SoftDeletePlan(_ context.Context, userID, spaceID, planID uint64, at time.Time) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	cur, ok := r.plans[planID]
	if !ok || cur.UserID != userID || cur.SpaceID != spaceID || cur.IsDeleted {
		return apperr.ErrNotFound
	}
	cur.IsDeleted = true
	cur.UpdatedAt = at
	r.plans[planID] = cur
	return nil
}

// ResolveTaskPlan 反查任务所属计划 publicId。
func (r *Repo) ResolveTaskPlan(_ context.Context, userID, spaceID uint64, taskPublicID string) (string, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for _, tk := range r.tasks {
		if tk.UserID == userID && tk.SpaceID == spaceID && tk.PublicID == taskPublicID && !tk.IsDeleted {
			if p, ok := r.plans[tk.PlanID]; ok && !p.IsDeleted {
				return p.PublicID, nil
			}
		}
	}
	return "", apperr.ErrNotFound
}

// UpdateTaskStatus 更新单任务完成态与状态枚举。
func (r *Repo) UpdateTaskStatus(
	_ context.Context,
	userID, spaceID, planID uint64,
	taskPublicID string,
	completed bool,
	status plan.Status,
	at time.Time,
) (plan.Task, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for id, tk := range r.tasks {
		if tk.UserID == userID && tk.SpaceID == spaceID && tk.PlanID == planID &&
			tk.PublicID == taskPublicID && !tk.IsDeleted {
			tk.IsCompleted = completed
			tk.Status = status
			tk.UpdatedAt = at
			r.tasks[id] = tk
			return tk, nil
		}
	}
	return plan.Task{}, apperr.ErrNotFound
}

// SoftDeleteTask 软删除单条任务。
func (r *Repo) SoftDeleteTask(
	_ context.Context,
	userID, spaceID, planID uint64,
	taskPublicID string,
	at time.Time,
) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	for id, tk := range r.tasks {
		if tk.UserID == userID && tk.SpaceID == spaceID && tk.PlanID == planID &&
			tk.PublicID == taskPublicID && !tk.IsDeleted {
			tk.IsDeleted = true
			tk.UpdatedAt = at
			r.tasks[id] = tk
			return nil
		}
	}
	return apperr.ErrNotFound
}

func (r *Repo) tasksForPlanLocked(p plan.Plan) []plan.Task {
	out := make([]plan.Task, 0)
	for _, tk := range r.tasks {
		if tk.PlanID == p.ID && !tk.IsDeleted {
			tk.PlanPublicID = p.PublicID
			tk.PlanStatus = p.Status
			out = append(out, tk)
		}
	}
	sortTasks(out)
	return out
}

func sortTasks(items []plan.Task) {
	sort.Slice(items, func(i, j int) bool {
		if !items[i].Date.Equal(items[j].Date) {
			return items[i].Date.Before(items[j].Date)
		}
		if items[i].StartTime != items[j].StartTime {
			return items[i].StartTime < items[j].StartTime
		}
		return items[i].ID < items[j].ID
	})
}
