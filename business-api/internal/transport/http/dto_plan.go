package httptransport

import (
	"strings"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
)

type planTaskReq struct {
	PublicID        string `json:"publicId"`
	Title           string `json:"title"`
	Date            string `json:"date"`
	StartTime       string `json:"startTime"`
	EndTime         string `json:"endTime"`
	DurationMinutes *int   `json:"durationMinutes"`
	Type            string `json:"type"`
	Note            string `json:"note"`
	Status          string `json:"status"`
	IsCompleted     bool   `json:"isCompleted"`
}

type createPlanReq struct {
	Title       string        `json:"title"`
	Description string        `json:"description"`
	PlanType    string        `json:"planType"`
	StartDate   string        `json:"startDate"`
	EndDate     string        `json:"endDate"`
	Status      *string       `json:"status"`
	IsLongTerm  bool          `json:"isLongTerm"`
	Tasks       []planTaskReq `json:"tasks"`
}

type updatePlanReq struct {
	Title       *string        `json:"title"`
	Description *string        `json:"description"`
	PlanType    *string        `json:"planType"`
	StartDate   *string        `json:"startDate"`
	EndDate     *string        `json:"endDate"`
	Status      *string        `json:"status"`
	IsLongTerm  *bool          `json:"isLongTerm"`
	Tasks       *[]planTaskReq `json:"tasks"`
}

type updateTaskReq struct {
	PlanPublicID string  `json:"planPublicId"`
	IsCompleted  *bool   `json:"isCompleted"`
	Status       *string `json:"status"`
}

type planTaskDTO struct {
	PublicID        string `json:"publicId"`
	PlanPublicID    string `json:"planPublicId"`
	Title           string `json:"title"`
	Date            string `json:"date"`
	StartTime       string `json:"startTime"`
	EndTime         string `json:"endTime"`
	DurationMinutes *int   `json:"durationMinutes,omitempty"`
	Type            string `json:"type"`
	Note            string `json:"note"`
	IsCompleted     bool   `json:"isCompleted"`
	Status          string `json:"status"`
}

type planDTO struct {
	PublicID    string        `json:"publicId"`
	Title       string        `json:"title"`
	Description string        `json:"description"`
	PlanType    string        `json:"planType"`
	StartDate   string        `json:"startDate"`
	EndDate     string        `json:"endDate"`
	Status      string        `json:"status"`
	Source      string        `json:"source"`
	IsLongTerm  bool          `json:"isLongTerm"`
	Tasks       []planTaskDTO `json:"tasks"`
	CreatedAt   string        `json:"createdAt"`
	UpdatedAt   string        `json:"updatedAt"`
}

type weekPlansDTO struct {
	WeekStart string        `json:"weekStart"`
	WeekEnd   string        `json:"weekEnd"`
	Tasks     []planTaskDTO `json:"tasks"`
}

func toTaskInputs(raw []planTaskReq) ([]plan.TaskInput, error) {
	out := make([]plan.TaskInput, 0, len(raw))
	for _, it := range raw {
		d, err := parseYMD(it.Date)
		if err != nil {
			return nil, err
		}
		st := plan.Status(strings.ToUpper(strings.TrimSpace(it.Status)))
		if st != "" && !st.Valid() {
			return nil, apperr.Invalid("任务状态不合法")
		}
		out = append(out, plan.TaskInput{
			PublicID:        it.PublicID,
			Title:           it.Title,
			Date:            d,
			StartTime:       it.StartTime,
			EndTime:         it.EndTime,
			DurationMinutes: it.DurationMinutes,
			Type:            it.Type,
			Note:            it.Note,
			Status:          st,
			IsCompleted:     it.IsCompleted,
		})
	}
	return out, nil
}

func toPlanTaskDTO(t plan.Task) planTaskDTO {
	return planTaskDTO{
		PublicID:        t.PublicID,
		PlanPublicID:    t.PlanPublicID,
		Title:           t.Title,
		Date:            t.Date.Format("2006-01-02"),
		StartTime:       t.StartTime,
		EndTime:         t.EndTime,
		DurationMinutes: t.DurationMinutes,
		Type:            t.Type,
		Note:            t.Note,
		IsCompleted:     t.IsCompleted,
		Status:          string(t.Status),
	}
}

func toPlanDTO(p plan.Plan) planDTO {
	tasks := make([]planTaskDTO, 0, len(p.Tasks))
	for _, t := range p.Tasks {
		tasks = append(tasks, toPlanTaskDTO(t))
	}
	return planDTO{
		PublicID:    p.PublicID,
		Title:       p.Title,
		Description: p.Description,
		PlanType:    p.PlanType,
		StartDate:   p.StartDate.Format("2006-01-02"),
		EndDate:     p.EndDate.Format("2006-01-02"),
		Status:      string(p.Status),
		Source:      string(p.Source),
		IsLongTerm:  p.IsLongTerm,
		Tasks:       tasks,
		CreatedAt:   fmtTime(p.CreatedAt),
		UpdatedAt:   fmtTime(p.UpdatedAt),
	}
}

func toWeekDTO(v plan.WeekView) weekPlansDTO {
	tasks := make([]planTaskDTO, 0, len(v.Tasks))
	for _, t := range v.Tasks {
		tasks = append(tasks, toPlanTaskDTO(t))
	}
	return weekPlansDTO{
		WeekStart: v.WeekStart.Format("2006-01-02"),
		WeekEnd:   v.WeekEnd.Format("2006-01-02"),
		Tasks:     tasks,
	}
}
