package plan

import (
	"context"
	"crypto/rand"
	"encoding/base32"
	"errors"
	"fmt"
	"sort"
	"strings"
	"time"
)

const planIDAttempts = 3

// Service exposes study-plan operations. Every operation resolves the active
// space from the authenticated actor; callers must never pass a client-owned
// userId as authority.
type Service interface {
	Week(ctx context.Context, actorUserID string, weekStart *time.Time) (WeekView, error)
	Range(ctx context.Context, actorUserID string, start, end time.Time) (WeekView, error)
	Create(ctx context.Context, actorUserID string, input CreateInput) (Plan, error)
	Update(ctx context.Context, actorUserID, planPublicID string, input UpdateInput) (Plan, error)
	SetTaskCompleted(
		ctx context.Context,
		actorUserID string,
		planPublicID string,
		taskPublicID string,
		completed bool,
	) (Task, error)
	DeleteTask(ctx context.Context, actorUserID, planPublicID, taskPublicID string) error
	Delete(ctx context.Context, actorUserID, planPublicID string) error

	// ResolveTaskPlan locates the owning plan for a task within the actor's
	// active space. It is used by transports that only know the task ID.
	ResolveTaskPlan(ctx context.Context, actorUserID, taskPublicID string) (string, error)
}

// Option customizes deterministic service behavior for tests.
type Option func(*service)

// WithClock overrides the service clock.
func WithClock(now func() time.Time) Option {
	return func(s *service) {
		if now != nil {
			s.now = now
		}
	}
}

// WithIDGenerator overrides opaque plan and task public-ID generation.
func WithIDGenerator(generate func() (string, error)) Option {
	return func(s *service) {
		if generate != nil {
			s.newID = generate
		}
	}
}

type service struct {
	repository Repository
	now        func() time.Time
	newID      func() (string, error)
}

// NewService creates a plan service with an explicit repository dependency.
func NewService(repository Repository, options ...Option) (Service, error) {
	if repository == nil {
		return nil, errors.New("plan repository is required")
	}
	svc := &service{
		repository: repository,
		now:        func() time.Time { return time.Now().UTC() },
		newID:      randomPublicID,
	}
	for _, option := range options {
		if option != nil {
			option(svc)
		}
	}
	return svc, nil
}

func (s *service) Week(
	ctx context.Context,
	actorUserID string,
	requestedWeekStart *time.Time,
) (WeekView, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return WeekView{}, err
	}
	now := s.now().UTC()
	weekStart, err := normalizeWeekStart(requestedWeekStart, now)
	if err != nil {
		return WeekView{}, err
	}
	weekEnd := weekStart.AddDate(0, 0, 6)

	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return WeekView{}, err
	}
	spaceID, err = normalizeSpaceID(spaceID)
	if err != nil {
		return WeekView{}, err
	}

	items, err := s.repository.ListWeekPlans(ctx, actor, spaceID, weekStart, weekEnd)
	if err != nil {
		return WeekView{}, err
	}

	tasks := make([]Task, 0)
	for _, item := range items {
		if item.IsDeleted || item.UserID != actor || item.SpaceID != spaceID {
			continue
		}
		status := deriveStatus(item, now)
		for _, task := range item.Tasks {
			if task.Date.Before(weekStart) || task.Date.After(weekEnd) {
				continue
			}
			task.PlanPublicID = item.PublicID
			task.PlanStatus = status
			tasks = append(tasks, task)
		}
	}
	sortTasks(tasks)
	return WeekView{
		WeekStart: weekStart,
		WeekEnd:   weekEnd,
		Tasks:     tasks,
	}, nil
}

func (s *service) Range(
	ctx context.Context,
	actorUserID string,
	start, end time.Time,
) (WeekView, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return WeekView{}, err
	}
	start = time.Date(start.Year(), start.Month(), start.Day(), 0, 0, 0, 0, time.UTC)
	end = time.Date(end.Year(), end.Month(), end.Day(), 0, 0, 0, 0, time.UTC)
	if end.Before(start) || end.Sub(start) > 366*24*time.Hour {
		return WeekView{}, ErrInvalidInput
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return WeekView{}, err
	}
	spaceID, err = normalizeSpaceID(spaceID)
	if err != nil {
		return WeekView{}, err
	}
	items, err := s.repository.ListWeekPlans(ctx, actor, spaceID, start, end)
	if err != nil {
		return WeekView{}, err
	}
	now := s.now().UTC()
	tasks := make([]Task, 0)
	for _, item := range items {
		if item.IsDeleted || item.UserID != actor || item.SpaceID != spaceID {
			continue
		}
		status := deriveStatus(item, now)
		for _, task := range item.Tasks {
			if task.Date.Before(start) || task.Date.After(end) {
				continue
			}
			task.PlanPublicID = item.PublicID
			task.PlanStatus = status
			tasks = append(tasks, task)
		}
	}
	sortTasks(tasks)
	return WeekView{WeekStart: start, WeekEnd: end, Tasks: tasks}, nil
}

func (s *service) Create(
	ctx context.Context,
	actorUserID string,
	input CreateInput,
) (Plan, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Plan{}, err
	}
	now := s.now().UTC()
	normalized, err := prepareCreateInput(input, now)
	if err != nil {
		return Plan{}, err
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return Plan{}, err
	}
	spaceID, err = normalizeSpaceID(spaceID)
	if err != nil {
		return Plan{}, err
	}

	for attempt := 0; attempt < planIDAttempts; attempt++ {
		publicID, idErr := s.nextPublicID()
		if idErr != nil {
			return Plan{}, fmt.Errorf("generate plan id: %w", idErr)
		}
		item := Plan{
			PublicID:    publicID,
			UserID:      actor,
			SpaceID:     spaceID,
			Title:       normalized.Title,
			Description: normalized.Description,
			PlanType:    normalized.PlanType,
			StartDate:   normalized.StartDate,
			EndDate:     normalized.EndDate,
			Status:      normalized.Status,
			Source:      normalized.Source,
			IsLongTerm:  normalized.IsLongTerm,
			Tasks:       tasksToDomain(normalized.Tasks, publicID),
			CreatedAt:   now,
			UpdatedAt:   now,
		}
		if err := s.assignMissingTaskIDs(&item); err != nil {
			return Plan{}, err
		}
		item.Status = deriveStatus(item, now)
		created, createErr := s.repository.CreatePlan(ctx, actor, spaceID, item)
		if errors.Is(createErr, ErrPlanConflict) {
			continue
		}
		if createErr != nil {
			return Plan{}, createErr
		}
		return clonePlan(created), nil
	}
	return Plan{}, ErrPlanConflict
}

func (s *service) Update(
	ctx context.Context,
	actorUserID, planPublicID string,
	input UpdateInput,
) (Plan, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Plan{}, err
	}
	publicID, err := normalizePlanID(planPublicID)
	if err != nil {
		return Plan{}, err
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return Plan{}, err
	}
	spaceID, err = normalizeSpaceID(spaceID)
	if err != nil {
		return Plan{}, err
	}
	current, err := s.repository.GetPlan(ctx, actor, spaceID, publicID)
	if err != nil {
		return Plan{}, err
	}
	if current.IsDeleted || current.UserID != actor || current.SpaceID != spaceID {
		return Plan{}, ErrPlanNotFound
	}
	now := s.now().UTC()
	updated, replaceTasks, err := prepareUpdate(current, input, now)
	if err != nil {
		return Plan{}, err
	}
	updated.UpdatedAt = now
	if err := s.assignMissingTaskIDs(&updated); err != nil {
		return Plan{}, err
	}
	stored, err := s.repository.UpdatePlan(ctx, actor, spaceID, updated, replaceTasks)
	if err != nil {
		return Plan{}, err
	}
	return clonePlan(stored), nil
}

func (s *service) SetTaskCompleted(
	ctx context.Context,
	actorUserID string,
	planPublicID string,
	taskPublicID string,
	completed bool,
) (Task, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return Task{}, err
	}
	planID, err := normalizePlanID(planPublicID)
	if err != nil {
		return Task{}, err
	}
	taskID, err := normalizePlanID(taskPublicID)
	if err != nil {
		return Task{}, ErrInvalidTask
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return Task{}, err
	}
	spaceID, err = normalizeSpaceID(spaceID)
	if err != nil {
		return Task{}, err
	}
	current, err := s.repository.GetPlan(ctx, actor, spaceID, planID)
	if err != nil {
		return Task{}, err
	}
	var target *Task
	taskInputs := make([]TaskInput, 0, len(current.Tasks))
	for index := range current.Tasks {
		task := current.Tasks[index]
		if task.PublicID == taskID {
			task.IsCompleted = completed
			target = &task
		}
		taskInputs = append(taskInputs, TaskInput{
			PublicID:    task.PublicID,
			Title:       task.Title,
			Date:        task.Date,
			StartTime:   task.StartTime,
			EndTime:     task.EndTime,
			Type:        task.Type,
			Note:        task.Note,
			IsCompleted: task.IsCompleted,
		})
	}
	if target == nil {
		return Task{}, ErrPlanNotFound
	}
	current.Tasks = make([]Task, 0, len(taskInputs))
	for _, input := range taskInputs {
		current.Tasks = append(current.Tasks, Task{
			PublicID:     input.PublicID,
			PlanPublicID: current.PublicID,
			Title:        input.Title,
			Date:         input.Date,
			StartTime:    input.StartTime,
			EndTime:      input.EndTime,
			Type:         input.Type,
			Note:         input.Note,
			IsCompleted:  input.IsCompleted,
			PlanStatus:   current.Status,
		})
	}
	current.UpdatedAt = s.now().UTC()
	stored, err := s.repository.UpdatePlan(ctx, actor, spaceID, current, true)
	if err != nil {
		return Task{}, err
	}
	for _, task := range stored.Tasks {
		if task.PublicID == taskID {
			return task, nil
		}
	}
	return Task{}, ErrPlanNotFound
}

func (s *service) Delete(ctx context.Context, actorUserID, planPublicID string) error {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return err
	}
	publicID, err := normalizePlanID(planPublicID)
	if err != nil {
		return err
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return err
	}
	spaceID, err = normalizeSpaceID(spaceID)
	if err != nil {
		return err
	}
	return s.repository.SoftDeletePlan(ctx, actor, spaceID, publicID, s.now().UTC())
}

func (s *service) ResolveTaskPlan(
	ctx context.Context,
	actorUserID string,
	taskPublicID string,
) (string, error) {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return "", err
	}
	taskID, err := normalizePlanID(taskPublicID)
	if err != nil {
		return "", ErrInvalidTask
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return "", err
	}
	spaceID, err = normalizeSpaceID(spaceID)
	if err != nil {
		return "", err
	}
	now := s.now().UTC()
	items, err := s.repository.ListWeekPlans(
		ctx,
		actor,
		spaceID,
		dateOnly(now.AddDate(0, 0, -MaxPlanRangeDays)),
		dateOnly(now.AddDate(0, 0, MaxPlanRangeDays)),
	)
	if err != nil {
		return "", err
	}
	owners := make(map[string]struct{})
	for _, item := range items {
		if item.IsDeleted || item.UserID != actor || item.SpaceID != spaceID {
			continue
		}
		for _, task := range item.Tasks {
			if task.PublicID == taskID {
				owners[item.PublicID] = struct{}{}
			}
		}
	}
	switch len(owners) {
	case 1:
		for planID := range owners {
			return planID, nil
		}
	case 0:
		return "", ErrPlanNotFound
	default:
		return "", ErrInvalidTask
	}
	return "", ErrPlanNotFound
}
func (s *service) DeleteTask(
	ctx context.Context,
	actorUserID, planPublicID, taskPublicID string,
) error {
	actor, err := normalizeActorID(actorUserID)
	if err != nil {
		return err
	}
	planID, err := normalizePlanID(planPublicID)
	if err != nil {
		return err
	}
	taskID, err := normalizePlanID(taskPublicID)
	if err != nil {
		return ErrInvalidTask
	}
	spaceID, err := s.repository.ResolveActiveSpaceID(ctx, actor)
	if err != nil {
		return err
	}
	spaceID, err = normalizeSpaceID(spaceID)
	if err != nil {
		return err
	}
	current, err := s.repository.GetPlan(ctx, actor, spaceID, planID)
	if err != nil {
		return err
	}
	remaining := make([]Task, 0, len(current.Tasks))
	found := false
	for _, task := range current.Tasks {
		if task.PublicID == taskID {
			found = true
			continue
		}
		remaining = append(remaining, task)
	}
	if !found {
		return ErrPlanNotFound
	}
	current.Tasks = remaining
	current.UpdatedAt = s.now().UTC()
	_, err = s.repository.UpdatePlan(ctx, actor, spaceID, current, true)
	return err
}

func (s *service) assignMissingTaskIDs(item *Plan) error {
	seen := make(map[string]struct{}, len(item.Tasks))
	for index := range item.Tasks {
		item.Tasks[index].PlanPublicID = item.PublicID
		if item.Tasks[index].PublicID == "" {
			publicID, err := s.nextPublicID()
			if err != nil {
				return fmt.Errorf("generate task id: %w", err)
			}
			item.Tasks[index].PublicID = publicID
		}
		if _, exists := seen[item.Tasks[index].PublicID]; exists {
			return ErrPlanConflict
		}
		seen[item.Tasks[index].PublicID] = struct{}{}
	}
	sortTasks(item.Tasks)
	return nil
}

func (s *service) nextPublicID() (string, error) {
	id, err := s.newID()
	if err != nil {
		return "", err
	}
	id = strings.TrimSpace(id)
	if !validPublicID(id) {
		return "", errors.New("public id generator must return exactly 26 base32 characters")
	}
	return id, nil
}

func sortTasks(tasks []Task) {
	sort.SliceStable(tasks, func(i, j int) bool {
		if tasks[i].Date.Equal(tasks[j].Date) {
			if tasks[i].StartTime == tasks[j].StartTime {
				if tasks[i].PlanPublicID == tasks[j].PlanPublicID {
					return tasks[i].PublicID < tasks[j].PublicID
				}
				return tasks[i].PlanPublicID < tasks[j].PlanPublicID
			}
			if tasks[i].StartTime == "" {
				return false
			}
			if tasks[j].StartTime == "" {
				return true
			}
			return tasks[i].StartTime < tasks[j].StartTime
		}
		return tasks[i].Date.Before(tasks[j].Date)
	})
}

var publicIDEncoding = base32.NewEncoding("0123456789ABCDEFGHJKMNPQRSTVWXYZ").WithPadding(base32.NoPadding)

func randomPublicID() (string, error) {
	var value [16]byte
	if _, err := rand.Read(value[:]); err != nil {
		return "", err
	}
	// Sixteen bytes encode to exactly the 26 ASCII characters accepted by the
	// CHAR(26) public_id columns.
	return publicIDEncoding.EncodeToString(value[:]), nil
}


