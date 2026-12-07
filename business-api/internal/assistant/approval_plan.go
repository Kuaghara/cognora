package assistant

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

type rawPlanDraft struct {
	Title           string            `json:"title"`
	Description     string            `json:"description"`
	PlanType        string            `json:"planType"`
	Goal            string            `json:"goal"`
	StartDate       string            `json:"startDate"`
	EndDate         string            `json:"endDate"`
	DateRange       int               `json:"dateRange"`
	TaskCountPerDay int               `json:"taskCountPerDay"`
	DurationMinutes int               `json:"durationMinutes"`
	KnowledgeTags   []string          `json:"knowledgeTags"`
	Tasks           []rawDraftTaskArg `json:"tasks"`
}

type rawDraftTaskArg struct {
	Title           string `json:"title"`
	Date            string `json:"date"`
	StartTime       string `json:"startTime"`
	EndTime         string `json:"endTime"`
	DurationMinutes *int   `json:"durationMinutes"`
	Type            string `json:"type"`
	Note            string `json:"note"`
}

func parsePlanDraftArgs(raw json.RawMessage, now time.Time) (ApprovedPlanInput, error) {
	var arg rawPlanDraft
	if err := json.Unmarshal(raw, &arg); err != nil {
		return ApprovedPlanInput{}, apperr.Invalid("学习计划草案参数不合法")
	}
	title := strings.TrimSpace(arg.Title)
	if title == "" {
		title = strings.TrimSpace(arg.Goal)
	}
	if title == "" {
		return ApprovedPlanInput{}, apperr.Invalid("计划目标或标题不能为空")
	}
	start, end, err := resolveDraftDates(arg, now)
	if err != nil {
		return ApprovedPlanInput{}, err
	}
	tasks, err := buildDraftTasks(arg, title, start, end)
	if err != nil {
		return ApprovedPlanInput{}, err
	}
	planType := strings.TrimSpace(arg.PlanType)
	if planType == "" {
		planType = "STUDY"
	}
	return ApprovedPlanInput{
		Title:       title,
		Description: strings.TrimSpace(arg.Description),
		PlanType:    planType,
		StartDate:   start,
		EndDate:     end,
		Tasks:       tasks,
	}, nil
}

func resolveDraftDates(arg rawPlanDraft, now time.Time) (time.Time, time.Time, error) {
	if arg.StartDate != "" && arg.EndDate != "" {
		s, err := time.Parse("2006-01-02", strings.TrimSpace(arg.StartDate))
		if err != nil {
			return time.Time{}, time.Time{}, apperr.Invalid("startDate 格式必须为 yyyy-MM-dd")
		}
		e, err := time.Parse("2006-01-02", strings.TrimSpace(arg.EndDate))
		if err != nil {
			return time.Time{}, time.Time{}, apperr.Invalid("endDate 格式必须为 yyyy-MM-dd")
		}
		days := int(e.Sub(s)/(24*time.Hour)) + 1
		if e.Before(s) || days > maxDraftDays {
			return time.Time{}, time.Time{}, apperr.Invalid("计划草案日期范围须在 1 到 30 天之间")
		}
		return s.UTC(), e.UTC(), nil
	}
	days := arg.DateRange
	if days < 1 || days > maxDraftDays {
		return time.Time{}, time.Time{}, apperr.Invalid("dateRange 必须在 1 到 30 天之间")
	}
	local := now.In(cstZone)
	start := time.Date(local.Year(), local.Month(), local.Day(), 0, 0, 0, 0, time.UTC)
	return start, start.AddDate(0, 0, days-1), nil
}

func buildDraftTasks(arg rawPlanDraft, title string, start, end time.Time) ([]ApprovedPlanTask, error) {
	if len(arg.Tasks) > 0 {
		out := make([]ApprovedPlanTask, 0, len(arg.Tasks))
		for _, tk := range arg.Tasks {
			d, err := time.Parse("2006-01-02", strings.TrimSpace(tk.Date))
			if err != nil || strings.TrimSpace(tk.Title) == "" {
				return nil, apperr.Invalid("计划任务标题或日期格式不合法")
			}
			out = append(out, ApprovedPlanTask{
				Title:           strings.TrimSpace(tk.Title),
				Date:            d.UTC(),
				StartTime:       strings.TrimSpace(tk.StartTime),
				EndTime:         strings.TrimSpace(tk.EndTime),
				DurationMinutes: tk.DurationMinutes,
				Type:            strings.TrimSpace(tk.Type),
				Note:            strings.TrimSpace(tk.Note),
			})
		}
		return out, nil
	}
	perDay := arg.TaskCountPerDay
	if perDay <= 0 {
		perDay = 1
	}
	dur := arg.DurationMinutes
	if dur <= 0 {
		dur = 30
	}
	days := int(end.Sub(start)/(24*time.Hour)) + 1
	out := make([]ApprovedPlanTask, 0, min(days*perDay, 100))
	for d := 0; d < days && len(out) < 100; d++ {
		day := start.AddDate(0, 0, d)
		for k := 0; k < perDay && len(out) < 100; k++ {
			durCopy := dur
			label := title
			if len(arg.KnowledgeTags) > 0 {
				label = arg.KnowledgeTags[(d*perDay+k)%len(arg.KnowledgeTags)]
			}
			out = append(out, ApprovedPlanTask{
				Title:           fmt.Sprintf("%s · 第%d天任务%d", label, d+1, k+1),
				Date:            day,
				DurationMinutes: &durCopy,
				Type:            "STUDY",
			})
		}
	}
	return out, nil
}

func parseDeletePlanID(raw json.RawMessage) (string, error) {
	var body struct {
		PlanPublicID string `json:"planPublicId"`
	}
	if err := json.Unmarshal(raw, &body); err != nil || strings.TrimSpace(body.PlanPublicID) == "" {
		return "", apperr.Invalid("缺少待删除的 planPublicId")
	}
	return strings.TrimSpace(body.PlanPublicID), nil
}
