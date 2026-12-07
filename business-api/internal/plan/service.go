package plan

import (
	"context"
	"errors"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/database"
)

// Deps 聚合学习计划领域服务依赖。
type Deps struct {
	DB     *database.DB
	Repo   Repository
	Spaces SpaceResolver
	Clock  cognorautil.Clock
}

// Service 编排学习计划周查询、CRUD 及可供审批执行器与工具层在 InTx 内复用的原子方法。
type Service struct {
	db     *database.DB
	repo   Repository
	spaces SpaceResolver
	clock  cognorautil.Clock
}

// NewService 构造学习计划领域服务。
func NewService(d Deps) *Service {
	if d.Clock == nil {
		d.Clock = cognorautil.RealClock{}
	}
	return &Service{
		db:     d.DB,
		repo:   d.Repo,
		spaces: d.Spaces,
		clock:  d.Clock,
	}
}

func (s *Service) runTx(ctx context.Context, fn func(context.Context) error) error {
	if s.db != nil {
		return s.db.InTx(ctx, fn)
	}
	return fn(ctx)
}

// Week 按 CST（Asia/Shanghai）口径查询从 weekStart 起连续 7 天的任务视图。
func (s *Service) Week(
	ctx context.Context,
	actorPublicID string,
	weekStart *time.Time,
) (WeekView, error) {
	sp, err := s.spaces.ResolveSpace(ctx, actorPublicID, "")
	if err != nil {
		return WeekView{}, err
	}
	start := TodayCST(s.clock.Now())
	if weekStart != nil && !weekStart.IsZero() {
		start = NormalizeDate(*weekStart)
	}
	end := start.AddDate(0, 0, 6)
	tasks, err := s.repo.ListWeekTasks(ctx, sp.UserID, sp.SpaceID, start, end)
	if err != nil {
		return WeekView{}, err
	}
	return WeekView{WeekStart: start, WeekEnd: end, Tasks: tasks}, nil
}

// QueryPlans 为 plan_query 工具按预设时间范围与状态查询当前激活空间计划。
func (s *Service) QueryPlans(
	ctx context.Context,
	actorPublicID string,
	filter QueryFilter,
) ([]Plan, error) {
	if !filter.Range.Valid() {
		return nil, apperr.Invalid("查询时间范围不合法")
	}
	for _, st := range filter.Statuses {
		if !st.Valid() {
			return nil, apperr.Invalid("计划状态筛选条件不合法")
		}
	}
	sp, err := s.spaces.ResolveSpace(ctx, actorPublicID, "")
	if err != nil {
		return nil, err
	}
	limit := filter.Limit
	if limit <= 0 || limit > 50 {
		limit = 20
	}
	today := TodayCST(s.clock.Now())
	var start, end *time.Time
	switch filter.Range {
	case RangeThisWeek:
		st, en := today, today.AddDate(0, 0, 6)
		start, end = &st, &en
	case RangeLast7Days:
		st, en := today.AddDate(0, 0, -6), today
		start, end = &st, &en
	}
	items, err := s.repo.QueryPlans(ctx, sp.UserID, sp.SpaceID, start, end, filter.Statuses, limit)
	if err != nil {
		return nil, err
	}
	for i := range items {
		items[i].UserPublicID = sp.UserPublicID
		items[i].SpacePublicID = sp.SpacePublicID
	}
	return items, nil
}

// Get 读取当前激活空间内的单个学习计划。
func (s *Service) Get(ctx context.Context, actorPublicID, planPublicID string) (Plan, error) {
	sp, err := s.spaces.ResolveSpace(ctx, actorPublicID, "")
	if err != nil {
		return Plan{}, err
	}
	item, err := s.repo.GetPlan(ctx, sp.UserID, sp.SpaceID, strings.TrimSpace(planPublicID))
	if errors.Is(err, apperr.ErrNotFound) {
		return Plan{}, ErrNotFound
	}
	if err != nil {
		return Plan{}, err
	}
	item.UserPublicID = sp.UserPublicID
	item.SpacePublicID = sp.SpacePublicID
	return item, nil
}

// CreatePlanWithTasks 在单事务内原子写入计划与批量子任务（自动复用外层审批 InTx）。
func (s *Service) CreatePlanWithTasks(
	ctx context.Context,
	actorPublicID string,
	in CreateInput,
) (Plan, error) {
	sp, err := s.spaces.ResolveSpace(ctx, actorPublicID, "")
	if err != nil {
		return Plan{}, err
	}
	now := s.clock.Now().UTC()
	planRec, tasks, err := buildNewPlan(sp.UserID, sp.SpaceID, sp.UserPublicID, sp.SpacePublicID, in, now)
	if err != nil {
		return Plan{}, err
	}

	var created Plan
	err = s.runTx(ctx, func(txCtx context.Context) error {
		saved, cErr := s.repo.CreatePlan(txCtx, planRec)
		if cErr != nil {
			return cErr
		}
		for i := range tasks {
			tasks[i].PlanID = saved.ID
			tasks[i].PlanPublicID = saved.PublicID
			tasks[i].PlanStatus = saved.Status
		}
		if err := s.repo.InsertTasksBatch(txCtx, tasks); err != nil {
			return err
		}
		saved.Tasks = tasks
		created = saved
		return nil
	})
	if err != nil {
		return Plan{}, err
	}
	return created, nil
}

// UpdatePlan 增量更新计划字段并支持在单事务内整批替换子任务（供 PATCH 与 plan_update 工具复用）。
func (s *Service) UpdatePlan(
	ctx context.Context,
	actorPublicID, planPublicID string,
	in UpdateInput,
) (Plan, error) {
	sp, err := s.spaces.ResolveSpace(ctx, actorPublicID, "")
	if err != nil {
		return Plan{}, err
	}
	now := s.clock.Now().UTC()
	var updated Plan
	err = s.runTx(ctx, func(txCtx context.Context) error {
		cur, findErr := s.repo.GetPlan(txCtx, sp.UserID, sp.SpaceID, strings.TrimSpace(planPublicID))
		if errors.Is(findErr, apperr.ErrNotFound) {
			return ErrNotFound
		}
		if findErr != nil {
			return findErr
		}
		if err := applyPlanPatch(&cur, in, now); err != nil {
			return err
		}
		if err := s.repo.UpdatePlan(txCtx, cur); err != nil {
			return err
		}
		if err := s.syncUpdatedTasks(txCtx, &cur, in.Tasks, now); err != nil {
			return err
		}
		cur.UserPublicID = sp.UserPublicID
		cur.SpacePublicID = sp.SpacePublicID
		updated = cur
		return nil
	})
	if err != nil {
		return Plan{}, err
	}
	return updated, nil
}

func (s *Service) syncUpdatedTasks(
	ctx context.Context,
	cur *Plan,
	nextTasks *[]TaskInput,
	now time.Time,
) error {
	if nextTasks == nil {
		for i := range cur.Tasks {
			cur.Tasks[i].PlanStatus = cur.Status
		}
		return nil
	}
	tasks, err := buildTasks(cur.UserID, cur.SpaceID, cur.ID, cur.PublicID, cur.Status, *nextTasks, now)
	if err != nil {
		return err
	}
	if err := s.repo.SoftDeletePlanTasks(ctx, cur.UserID, cur.SpaceID, cur.ID, now); err != nil {
		return err
	}
	if err := s.repo.InsertTasksBatch(ctx, tasks); err != nil {
		return err
	}
	cur.Tasks = tasks
	return nil
}

// DeletePlan 在单事务内软删除计划及下属任务（供 HTTP DELETE 与审批 plan_delete_confirm 复用）。
func (s *Service) DeletePlan(ctx context.Context, actorPublicID, planPublicID string) error {
	sp, err := s.spaces.ResolveSpace(ctx, actorPublicID, "")
	if err != nil {
		return err
	}
	now := s.clock.Now().UTC()
	return s.runTx(ctx, func(txCtx context.Context) error {
		cur, findErr := s.repo.GetPlan(txCtx, sp.UserID, sp.SpaceID, strings.TrimSpace(planPublicID))
		if errors.Is(findErr, apperr.ErrNotFound) {
			return ErrNotFound
		}
		if findErr != nil {
			return findErr
		}
		if err := s.repo.SoftDeletePlanTasks(txCtx, sp.UserID, sp.SpaceID, cur.ID, now); err != nil {
			return err
		}
		return s.repo.SoftDeletePlan(txCtx, sp.UserID, sp.SpaceID, cur.ID, now)
	})
}

// PreviewDelete 返回只读删除影响摘要，供助学团 plan_delete_preview 使用。
func (s *Service) PreviewDelete(
	ctx context.Context,
	actorPublicID, planPublicID string,
) (DeletePreview, error) {
	item, err := s.Get(ctx, actorPublicID, planPublicID)
	if err != nil {
		return DeletePreview{}, err
	}
	return DeletePreview{
		PlanPublicID: item.PublicID,
		Title:        item.Title,
		StartDate:    item.StartDate,
		EndDate:      item.EndDate,
		TaskCount:    len(item.Tasks),
	}, nil
}
