package plan

import (
	"regexp"
	"sort"
	"strings"
	"time"
	"unicode/utf8"
)

var publicIDPattern = regexp.MustCompile(`^[0-9A-Z]{26}$`)

func normalizeActorID(raw string) (string, error) {
	value := strings.TrimSpace(raw)
	if value == "" {
		return "", ErrInvalidActorID
	}
	return value, nil
}

func normalizeSpaceID(raw string) (string, error) {
	value := strings.TrimSpace(raw)
	if value == "" {
		return "", ErrInvalidSpaceID
	}
	return value, nil
}

func normalizePlanID(raw string) (string, error) {
	value := strings.TrimSpace(raw)
	if !validPublicID(value) {
		return "", ErrInvalidPlanID
	}
	return value, nil
}

func validPublicID(value string) bool {
	return publicIDPattern.MatchString(value)
}

func normalizeDate(value time.Time) (time.Time, error) {
	if value.IsZero() {
		return time.Time{}, ErrInvalidInput
	}
	return dateOnly(value), nil
}

func normalizeWeekStart(value *time.Time, now time.Time) (time.Time, error) {
	if value == nil {
		return dateOnly(now), nil
	}
	normalized, err := normalizeDate(*value)
	if err != nil {
		return time.Time{}, ErrInvalidWeekStart
	}
	return normalized, nil
}

func dateOnly(value time.Time) time.Time {
	return time.Date(value.Year(), value.Month(), value.Day(), 0, 0, 0, 0, time.UTC)
}

func validatePlanRange(startDate, endDate time.Time) error {
	if endDate.Before(startDate) {
		return ErrInvalidInput
	}
	days := int(endDate.Sub(startDate).Hours()/24) + 1
	if days > MaxPlanRangeDays {
		return ErrDateRangeTooLong
	}
	return nil
}

func normalizeStatus(raw Status) (Status, error) {
	status := Status(strings.ToUpper(strings.TrimSpace(string(raw))))
	switch status {
	case StatusPending, StatusInProgress, StatusCompleted, StatusOverdue:
		return status, nil
	default:
		return "", ErrInvalidStatus
	}
}

func normalizeSource(raw Source) (Source, error) {
	source := Source(strings.ToUpper(strings.TrimSpace(string(raw))))
	if source == "" {
		return SourceManual, nil
	}
	switch source {
	case SourceManual, SourceAI:
		return source, nil
	default:
		return "", ErrInvalidSource
	}
}

func validateStatusForDate(status Status, startDate, endDate time.Time, now time.Time) error {
	if _, err := normalizeStatus(status); err != nil {
		return err
	}
	if status == StatusCompleted {
		return nil
	}
	today := dateOnly(now)
	switch {
	case today.Before(startDate):
		if status != StatusPending {
			return ErrInvalidStatus
		}
	case today.After(endDate):
		if status != StatusOverdue {
			return ErrInvalidStatus
		}
	default:
		if status != StatusInProgress {
			return ErrInvalidStatus
		}
	}
	return nil
}

func deriveStatus(item Plan, now time.Time) Status {
	if item.Status == StatusCompleted {
		return StatusCompleted
	}
	if len(item.Tasks) > 0 {
		allCompleted := true
		for _, task := range item.Tasks {
			if !task.IsCompleted {
				allCompleted = false
				break
			}
		}
		if allCompleted {
			return StatusCompleted
		}
	}
	today := dateOnly(now)
	switch {
	case today.Before(item.StartDate):
		return StatusPending
	case today.After(item.EndDate):
		return StatusOverdue
	default:
		return StatusInProgress
	}
}

func prepareCreateInput(input CreateInput, now time.Time) (CreateInput, error) {
	startDate, err := normalizeDate(input.StartDate)
	if err != nil {
		return CreateInput{}, ErrInvalidInput
	}
	endDate, err := normalizeDate(input.EndDate)
	if err != nil {
		return CreateInput{}, ErrInvalidInput
	}
	if err := validatePlanRange(startDate, endDate); err != nil {
		return CreateInput{}, err
	}

	title := strings.TrimSpace(input.Title)
	if title == "" || utf8.RuneCountInString(title) > 200 {
		return CreateInput{}, ErrInvalidInput
	}
	description := strings.TrimSpace(input.Description)
	if utf8.RuneCountInString(description) > 2000 {
		return CreateInput{}, ErrInvalidInput
	}
	planType := strings.TrimSpace(input.PlanType)
	if planType == "" || utf8.RuneCountInString(planType) > 32 {
		return CreateInput{}, ErrInvalidInput
	}

	source, err := normalizeSource(input.Source)
	if err != nil {
		return CreateInput{}, err
	}
	status := input.Status
	if status == "" {
		status = deriveStatus(Plan{StartDate: startDate, EndDate: endDate}, now)
	} else {
		status, err = normalizeStatus(status)
		if err != nil {
			return CreateInput{}, err
		}
		if err := validateStatusForDate(status, startDate, endDate, now); err != nil {
			return CreateInput{}, err
		}
	}

	tasks, err := prepareTaskInputs(input.Tasks, startDate, endDate, false)
	if err != nil {
		return CreateInput{}, err
	}
	return CreateInput{
		Title:       title,
		Description: description,
		PlanType:    planType,
		StartDate:   startDate,
		EndDate:     endDate,
		Status:      status,
		Source:      source,
		IsLongTerm:  input.IsLongTerm,
		Tasks:       tasks,
	}, nil
}

func prepareUpdate(current Plan, input UpdateInput, now time.Time) (Plan, bool, error) {
	updated := clonePlan(current)
	replaceTasks := input.Tasks != nil
	if input.Title != nil {
		updated.Title = strings.TrimSpace(*input.Title)
	}
	if input.Description != nil {
		updated.Description = strings.TrimSpace(*input.Description)
	}
	if input.PlanType != nil {
		updated.PlanType = strings.TrimSpace(*input.PlanType)
	}
	if input.IsLongTerm != nil {
		updated.IsLongTerm = *input.IsLongTerm
	}
	if input.StartDate != nil {
		value, err := normalizeDate(*input.StartDate)
		if err != nil {
			return Plan{}, false, ErrInvalidInput
		}
		updated.StartDate = value
	}
	if input.EndDate != nil {
		value, err := normalizeDate(*input.EndDate)
		if err != nil {
			return Plan{}, false, ErrInvalidInput
		}
		updated.EndDate = value
	}
	if updated.Title == "" || utf8.RuneCountInString(updated.Title) > 200 {
		return Plan{}, false, ErrInvalidInput
	}
	if utf8.RuneCountInString(updated.Description) > 2000 {
		return Plan{}, false, ErrInvalidInput
	}
	if updated.PlanType == "" || utf8.RuneCountInString(updated.PlanType) > 32 {
		return Plan{}, false, ErrInvalidInput
	}
	if err := validatePlanRange(updated.StartDate, updated.EndDate); err != nil {
		return Plan{}, false, err
	}

	if input.Tasks != nil {
		tasks, err := prepareTaskInputs(*input.Tasks, updated.StartDate, updated.EndDate, true)
		if err != nil {
			return Plan{}, false, err
		}
		updated.Tasks = tasksToDomain(tasks, updated.PublicID)
		updated.Status = ""
	} else {
		for index := range updated.Tasks {
			if updated.Tasks[index].Date.Before(updated.StartDate) || updated.Tasks[index].Date.After(updated.EndDate) {
				return Plan{}, false, ErrInvalidTask
			}
		}
	}

	if input.Status != nil {
		status, err := normalizeStatus(*input.Status)
		if err != nil {
			return Plan{}, false, err
		}
		if err := validateStatusForDate(status, updated.StartDate, updated.EndDate, now); err != nil {
			return Plan{}, false, err
		}
		updated.Status = status
	} else {
		updated.Status = deriveStatus(updated, now)
	}
	return updated, replaceTasks, nil
}

func prepareTaskInputs(
	tasks []TaskInput,
	startDate, endDate time.Time,
	preservePublicIDs bool,
) ([]TaskInput, error) {
	if len(tasks) > MaxTasksPerPlan {
		return nil, ErrTooManyTasks
	}
	result := make([]TaskInput, 0, len(tasks))
	seenIDs := make(map[string]struct{}, len(tasks))
	for _, input := range tasks {
		title := strings.TrimSpace(input.Title)
		if title == "" || utf8.RuneCountInString(title) > 200 {
			return nil, ErrInvalidTask
		}
		taskDate, err := normalizeDate(input.Date)
		if err != nil || taskDate.Before(startDate) || taskDate.After(endDate) {
			return nil, ErrInvalidTask
		}
		startTime, endTime, err := normalizeTimeRange(input.StartTime, input.EndTime)
		if err != nil {
			return nil, err
		}
		taskType := strings.TrimSpace(input.Type)
		if taskType == "" {
			taskType = "STUDY"
		}
		if utf8.RuneCountInString(taskType) > 32 {
			return nil, ErrInvalidTask
		}
		note := strings.TrimSpace(input.Note)
		if utf8.RuneCountInString(note) > 1000 {
			return nil, ErrInvalidTask
		}
		publicID := strings.TrimSpace(input.PublicID)
		if preservePublicIDs && publicID != "" {
			if !validPublicID(publicID) {
				return nil, ErrInvalidTask
			}
			if _, exists := seenIDs[publicID]; exists {
				return nil, ErrInvalidTask
			}
			seenIDs[publicID] = struct{}{}
		} else {
			publicID = ""
		}
		result = append(result, TaskInput{
			PublicID:    publicID,
			Title:       title,
			Date:        taskDate,
			StartTime:   startTime,
			EndTime:     endTime,
			Type:        taskType,
			Note:        note,
			IsCompleted: input.IsCompleted,
		})
	}
	sort.SliceStable(result, func(i, j int) bool {
		if result[i].Date.Equal(result[j].Date) {
			if result[i].StartTime == result[j].StartTime {
				return result[i].Title < result[j].Title
			}
			if result[i].StartTime == "" {
				return false
			}
			if result[j].StartTime == "" {
				return true
			}
			return result[i].StartTime < result[j].StartTime
		}
		return result[i].Date.Before(result[j].Date)
	})
	return result, nil
}

func normalizeTimeRange(rawStart, rawEnd string) (string, string, error) {
	startTime := strings.TrimSpace(rawStart)
	endTime := strings.TrimSpace(rawEnd)
	if startTime == "" && endTime == "" {
		return "", "", nil
	}
	if startTime == "" || endTime == "" {
		return "", "", ErrInvalidTask
	}
	startClock, err := normalizeClock(startTime)
	if err != nil {
		return "", "", err
	}
	endClock, err := normalizeClock(endTime)
	if err != nil {
		return "", "", err
	}
	if startClock >= endClock {
		return "", "", ErrInvalidTask
	}
	return startClock, endClock, nil
}

func normalizeClock(value string) (string, error) {
	for _, layout := range []string{"15:04", "15:04:05", "3:04"} {
		parsed, err := time.Parse(layout, value)
		if err == nil {
			return parsed.Format("15:04"), nil
		}
	}
	return "", ErrInvalidTask
}

func tasksToDomain(inputs []TaskInput, planPublicID string) []Task {
	tasks := make([]Task, 0, len(inputs))
	for _, input := range inputs {
		tasks = append(tasks, Task{
			PublicID:     input.PublicID,
			PlanPublicID: planPublicID,
			Title:        input.Title,
			Date:         input.Date,
			StartTime:    input.StartTime,
			EndTime:      input.EndTime,
			Type:         input.Type,
			Note:         input.Note,
			IsCompleted:  input.IsCompleted,
		})
	}
	return tasks
}

func clonePlan(item Plan) Plan {
	item.Tasks = append([]Task(nil), item.Tasks...)
	return item
}
