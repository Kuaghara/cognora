package plan

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// ResolveTaskPlan 根据任务 publicId 解析所属计划 publicId。
func (s *Service) ResolveTaskPlan(
	ctx context.Context,
	actorPublicID, taskPublicID string,
) (string, error) {
	sp, err := s.spaces.ResolveSpace(ctx, actorPublicID, "")
	if err != nil {
		return "", err
	}
	pid, err := s.repo.ResolveTaskPlan(ctx, sp.UserID, sp.SpaceID, strings.TrimSpace(taskPublicID))
	if errors.Is(err, apperr.ErrNotFound) {
		return "", ErrTaskNotFound
	}
	return pid, err
}

// UpdateTaskStatus 更新单任务状态并同步维护 is_completed 与 status。
func (s *Service) UpdateTaskStatus(
	ctx context.Context,
	actorPublicID, planPublicID, taskPublicID string,
	completed bool,
	status Status,
) (Task, error) {
	sp, err := s.spaces.ResolveSpace(ctx, actorPublicID, "")
	if err != nil {
		return Task{}, err
	}
	pid := strings.TrimSpace(planPublicID)
	if pid == "" {
		resolved, rErr := s.repo.ResolveTaskPlan(ctx, sp.UserID, sp.SpaceID, strings.TrimSpace(taskPublicID))
		if errors.Is(rErr, apperr.ErrNotFound) {
			return Task{}, ErrTaskNotFound
		}
		if rErr != nil {
			return Task{}, rErr
		}
		pid = resolved
	}
	cur, err := s.repo.GetPlan(ctx, sp.UserID, sp.SpaceID, pid)
	if errors.Is(err, apperr.ErrNotFound) {
		return Task{}, ErrNotFound
	}
	if err != nil {
		return Task{}, err
	}
	finalStatus, finalCompleted, err := syncTaskState(status, completed)
	if err != nil {
		return Task{}, err
	}
	updated, err := s.repo.UpdateTaskStatus(
		ctx,
		sp.UserID,
		sp.SpaceID,
		cur.ID,
		strings.TrimSpace(taskPublicID),
		finalCompleted,
		finalStatus,
		s.clock.Now().UTC(),
	)
	if errors.Is(err, apperr.ErrNotFound) {
		return Task{}, ErrTaskNotFound
	}
	return updated, err
}

// DeleteTask 软删除计划内的单条任务。
func (s *Service) DeleteTask(
	ctx context.Context,
	actorPublicID, planPublicID, taskPublicID string,
) error {
	sp, err := s.spaces.ResolveSpace(ctx, actorPublicID, "")
	if err != nil {
		return err
	}
	cur, err := s.repo.GetPlan(ctx, sp.UserID, sp.SpaceID, strings.TrimSpace(planPublicID))
	if errors.Is(err, apperr.ErrNotFound) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}
	err = s.repo.SoftDeleteTask(
		ctx,
		sp.UserID,
		sp.SpaceID,
		cur.ID,
		strings.TrimSpace(taskPublicID),
		s.clock.Now().UTC(),
	)
	if errors.Is(err, apperr.ErrNotFound) {
		return ErrTaskNotFound
	}
	return err
}

func buildNewPlan(
	userID, spaceID uint64,
	userPublicID, spacePublicID string,
	in CreateInput,
	now time.Time,
) (Plan, []Task, error) {
	title := strings.TrimSpace(in.Title)
	desc := strings.TrimSpace(in.Description)
	planType := strings.TrimSpace(in.PlanType)
	if planType == "" {
		planType = "STUDY"
	}
	if err := validatePlanFields(title, desc, planType); err != nil {
		return Plan{}, nil, err
	}
	src := in.Source
	if src == "" {
		src = SourceManual
	}
	if !src.Valid() {
		return Plan{}, nil, apperr.Invalid("计划来源不合法")
	}
	st := in.Status
	if st == "" {
		st = StatusPending
	}
	if !st.Valid() {
		return Plan{}, nil, apperr.Invalid("计划状态不合法")
	}
	start, end, err := validateDateRange(in.StartDate, in.EndDate, src, in.IsLongTerm)
	if err != nil {
		return Plan{}, nil, err
	}
	planPublicID := cognorautil.NewPublicID()
	tasks, err := buildTasks(userID, spaceID, 0, planPublicID, st, in.Tasks, now)
	if err != nil {
		return Plan{}, nil, err
	}
	rec := Plan{
		PublicID:      planPublicID,
		UserID:        userID,
		SpaceID:       spaceID,
		UserPublicID:  userPublicID,
		SpacePublicID: spacePublicID,
		Title:         title,
		Description:   desc,
		PlanType:      planType,
		StartDate:     start,
		EndDate:       end,
		Status:        st,
		Source:        src,
		IsLongTerm:    in.IsLongTerm,
		CreatedAt:     now,
		UpdatedAt:     now,
	}
	return rec, tasks, nil
}

func applyPlanPatch(cur *Plan, in UpdateInput, now time.Time) error {
	if in.Title != nil {
		t := strings.TrimSpace(*in.Title)
		if t == "" {
			return apperr.Invalid("计划标题不能为空")
		}
		cur.Title = t
	}
	if in.Description != nil {
		cur.Description = strings.TrimSpace(*in.Description)
	}
	if in.PlanType != nil && strings.TrimSpace(*in.PlanType) != "" {
		cur.PlanType = strings.TrimSpace(*in.PlanType)
	}
	if in.IsLongTerm != nil {
		cur.IsLongTerm = *in.IsLongTerm
	}
	if in.StartDate != nil {
		cur.StartDate = NormalizeDate(*in.StartDate)
	}
	if in.EndDate != nil {
		cur.EndDate = NormalizeDate(*in.EndDate)
	}
	if in.Status != nil {
		if !in.Status.Valid() {
			return apperr.Invalid("计划状态不合法")
		}
		cur.Status = *in.Status
	}
	if err := validatePlanFields(cur.Title, cur.Description, cur.PlanType); err != nil {
		return err
	}
	if _, _, err := validateDateRange(cur.StartDate, cur.EndDate, cur.Source, cur.IsLongTerm); err != nil {
		return err
	}
	cur.UpdatedAt = now
	return nil
}

func validatePlanFields(title, desc, planType string) error {
	if title == "" {
		return apperr.Invalid("计划标题不能为空")
	}
	if utf8.RuneCountInString(title) > MaxTitleRunes {
		return apperr.Invalid("计划标题不能超过 200 个字符")
	}
	if utf8.RuneCountInString(desc) > MaxDescRunes {
		return apperr.Invalid("计划描述不能超过 2000 个字符")
	}
	if utf8.RuneCountInString(planType) > MaxTypeRunes {
		return apperr.Invalid("计划类型不能超过 32 个字符")
	}
	return nil
}

func validateDateRange(startRaw, endRaw time.Time, src Source, longTerm bool) (time.Time, time.Time, error) {
	if startRaw.IsZero() || endRaw.IsZero() {
		return time.Time{}, time.Time{}, apperr.Invalid("计划起止日期不能为空")
	}
	start := NormalizeDate(startRaw)
	end := NormalizeDate(endRaw)
	if end.Before(start) {
		return time.Time{}, time.Time{}, apperr.Invalid("开始日期不能晚于结束日期")
	}
	days := int(end.Sub(start)/(24*time.Hour)) + 1
	if (src == SourceAI || !longTerm) && days > MaxPlanRangeDays {
		return time.Time{}, time.Time{}, apperr.Invalid(
			fmt.Sprintf("计划跨度不能超过 %d 天", MaxPlanRangeDays),
		)
	}
	return start, end, nil
}

func buildTasks(
	userID, spaceID, planID uint64,
	planPublicID string,
	planStatus Status,
	inputs []TaskInput,
	now time.Time,
) ([]Task, error) {
	if len(inputs) > MaxTasksPerPlan {
		return nil, apperr.Invalid(fmt.Sprintf("单计划任务数不能超过 %d 条", MaxTasksPerPlan))
	}
	out := make([]Task, 0, len(inputs))
	for _, in := range inputs {
		title := strings.TrimSpace(in.Title)
		if title == "" || in.Date.IsZero() {
			return nil, apperr.Invalid("任务标题和日期不能为空")
		}
		taskType := strings.TrimSpace(in.Type)
		if taskType == "" {
			taskType = DefaultTaskType
		}
		note := strings.TrimSpace(in.Note)
		if err := validateTaskFields(title, taskType, note); err != nil {
			return nil, err
		}
		startStr, endStr, durMins, err := NormalizeTimeSlot(in.StartTime, in.EndTime, in.DurationMinutes)
		if err != nil {
			return nil, err
		}
		st, completed, err := syncTaskState(in.Status, in.IsCompleted)
		if err != nil {
			return nil, err
		}
		// 始终签发新 public_id，避免替换写入时与已软删除行触发 uk_task_public_id 冲突或越界。
		out = append(out, Task{
			PublicID:        cognorautil.NewPublicID(),
			PlanID:          planID,
			PlanPublicID:    planPublicID,
			UserID:          userID,
			SpaceID:         spaceID,
			Title:           title,
			Date:            NormalizeDate(in.Date),
			StartTime:       startStr,
			EndTime:         endStr,
			DurationMinutes: durMins,
			Type:            taskType,
			Note:            note,
			Status:          st,
			IsCompleted:     completed,
			PlanStatus:      planStatus,
			CreatedAt:       now,
			UpdatedAt:       now,
		})
	}
	return out, nil
}

func validateTaskFields(title, taskType, note string) error {
	if utf8.RuneCountInString(title) > MaxTitleRunes {
		return apperr.Invalid("任务标题不能超过 200 个字符")
	}
	if utf8.RuneCountInString(taskType) > MaxTypeRunes {
		return apperr.Invalid("任务类型不能超过 32 个字符")
	}
	if utf8.RuneCountInString(note) > MaxNoteRunes {
		return apperr.Invalid("任务备注不能超过 1000 个字符")
	}
	return nil
}

func syncTaskState(status Status, completed bool) (Status, bool, error) {
	if status == "" {
		if completed {
			return StatusCompleted, true, nil
		}
		return StatusPending, false, nil
	}
	if !status.Valid() {
		return "", false, apperr.Invalid("任务状态不合法")
	}
	return status, status == StatusCompleted, nil
}
