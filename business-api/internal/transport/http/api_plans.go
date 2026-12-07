package httptransport

import (
	"fmt"
	"net/http"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/plan"
)

type planTaskRequest struct {
	PublicID    string   `json:"publicId"`
	Title       string   `json:"title"`
	Date        *apiDate `json:"date"`
	StartTime   string   `json:"startTime"`
	EndTime     string   `json:"endTime"`
	Type        string   `json:"type"`
	Note        string   `json:"note"`
	IsCompleted bool     `json:"isCompleted"`
}

type createPlanRequest struct {
	Title       string            `json:"title"`
	Description string            `json:"description"`
	PlanType    string            `json:"planType"`
	StartDate   *apiDate          `json:"startDate"`
	EndDate     *apiDate          `json:"endDate"`
	Status      *string           `json:"status"`
	IsLongTerm  bool              `json:"isLongTerm"`
	Tasks       []planTaskRequest `json:"tasks"`
}

type updatePlanRequest struct {
	Title       *string            `json:"title"`
	Description *string            `json:"description"`
	PlanType    *string            `json:"planType"`
	StartDate   *apiDate           `json:"startDate"`
	EndDate     *apiDate           `json:"endDate"`
	Status      *string            `json:"status"`
	IsLongTerm  *bool              `json:"isLongTerm"`
	Tasks       *[]planTaskRequest `json:"tasks"`
}

type updatePlanTaskRequest struct {
	PlanPublicID string `json:"planPublicId"`
	IsCompleted  bool   `json:"isCompleted"`
}

type planTaskDTO struct {
	PublicID     string `json:"publicId"`
	PlanPublicID string `json:"planPublicId"`
	Title        string `json:"title"`
	Date         string `json:"date"`
	StartTime    string `json:"startTime"`
	EndTime      string `json:"endTime"`
	Type         string `json:"type"`
	Note         string `json:"note"`
	IsCompleted  bool   `json:"isCompleted"`
	Status       string `json:"status,omitempty"`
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

type deletePlanDTO struct {
	Deleted  bool   `json:"deleted"`
	PublicID string `json:"publicId"`
}

func (a *API) handleWeekPlans(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	weekStart, err := apiParseWeekStart(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	view, err := a.plans.Week(r.Context(), actor, weekStart)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toWeekPlansDTO(view))
}

func (a *API) handleCreatePlan(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload createPlanRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if payload.StartDate == nil || payload.EndDate == nil ||
		!apiRequireStrings(payload.Title, payload.PlanType) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	tasks, err := apiPlanTaskInputs(payload.Tasks)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	status := plan.Status("")
	if payload.Status != nil {
		status = plan.Status(*payload.Status)
	}

	created, err := a.plans.Create(r.Context(), actor, plan.CreateInput{
		Title:       payload.Title,
		Description: payload.Description,
		PlanType:    payload.PlanType,
		StartDate:   *payload.StartDate.TimePointer(),
		EndDate:     *payload.EndDate.TimePointer(),
		Status:      status,
		Source:      plan.SourceManual,
		IsLongTerm:  payload.IsLongTerm,
		Tasks:       tasks,
	})
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toPlanDTO(created))
}

func (a *API) handleUpdatePlan(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	planPublicID, err := apiPathValue(r, "planPublicId")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload updatePlanRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	if payload.Title == nil &&
		payload.Description == nil &&
		payload.PlanType == nil &&
		payload.StartDate == nil &&
		payload.EndDate == nil &&
		payload.Status == nil &&
		payload.IsLongTerm == nil &&
		payload.Tasks == nil {
		apiWriteError(w, r, errInvalidRequest)
		return
	}

	var tasks *[]plan.TaskInput
	if payload.Tasks != nil {
		items, taskErr := apiPlanTaskInputs(*payload.Tasks)
		if taskErr != nil {
			apiWriteError(w, r, taskErr)
			return
		}
		tasks = &items
	}
	var status *plan.Status
	if payload.Status != nil {
		value := plan.Status(*payload.Status)
		status = &value
	}

	updated, err := a.plans.Update(r.Context(), actor, planPublicID, plan.UpdateInput{
		Title:       payload.Title,
		Description: payload.Description,
		PlanType:    payload.PlanType,
		StartDate:   payload.StartDate.TimePointer(),
		EndDate:     payload.EndDate.TimePointer(),
		Status:      status,
		IsLongTerm:  payload.IsLongTerm,
		Tasks:       tasks,
	})
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toPlanDTO(updated))
}

func (a *API) handleDeletePlan(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	planPublicID, err := apiPathValue(r, "planPublicId")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	if err := a.plans.Delete(r.Context(), actor, planPublicID); err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, deletePlanDTO{Deleted: true, PublicID: planPublicID})
}

func (a *API) handleDeletePlanTask(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	planPublicID, err := apiPathValue(r, "planPublicId")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	taskPublicID, err := apiPathValue(r, "taskPublicId")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	if err := a.plans.DeleteTask(r.Context(), actor, planPublicID, taskPublicID); err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, deletePlanDTO{Deleted: true, PublicID: taskPublicID})
}

func (a *API) handleUpdatePlanTask(w http.ResponseWriter, r *http.Request) {
	actor, err := apiActorPublicID(r)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	taskPublicID, err := apiPathValue(r, "taskPublicId")
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	var payload updatePlanTaskRequest
	if err := apiDecodeJSONObject(w, r, &payload); err != nil {
		apiWriteError(w, r, err)
		return
	}
	planPublicID := strings.TrimSpace(payload.PlanPublicID)
	if planPublicID == "" {
		resolved, resolveErr := a.plans.ResolveTaskPlan(r.Context(), actor, taskPublicID)
		if resolveErr != nil {
			apiWriteError(w, r, resolveErr)
			return
		}
		planPublicID = resolved
	} else if !apiRequireStrings(planPublicID) {
		apiWriteError(w, r, errInvalidRequest)
		return
	}
	task, err := a.plans.SetTaskCompleted(
		r.Context(),
		actor,
		planPublicID,
		taskPublicID,
		payload.IsCompleted,
	)
	if err != nil {
		apiWriteError(w, r, err)
		return
	}
	apiWriteSuccess(w, r, toPlanTaskDTO(task))
}

func apiParseWeekStart(r *http.Request) (*time.Time, error) {
	values, present := r.URL.Query()["weekStart"]
	if !present {
		return nil, nil
	}
	if len(values) != 1 || strings.TrimSpace(values[0]) == "" {
		return nil, fmt.Errorf("%w: weekStart must be one YYYY-MM-DD value", errInvalidRequest)
	}
	parsed, err := time.Parse("2006-01-02", strings.TrimSpace(values[0]))
	if err != nil {
		return nil, fmt.Errorf("%w: weekStart must use YYYY-MM-DD", errInvalidRequest)
	}
	value := parsed.UTC()
	return &value, nil
}

func apiPlanTaskInputs(payloads []planTaskRequest) ([]plan.TaskInput, error) {
	result := make([]plan.TaskInput, 0, len(payloads))
	for _, payload := range payloads {
		if payload.Date == nil || payload.Date.Time.IsZero() || !apiRequireStrings(payload.Title) {
			return nil, errInvalidRequest
		}
		result = append(result, plan.TaskInput{
			PublicID:    payload.PublicID,
			Title:       payload.Title,
			Date:        payload.Date.Time.UTC(),
			StartTime:   payload.StartTime,
			EndTime:     payload.EndTime,
			Type:        payload.Type,
			Note:        payload.Note,
			IsCompleted: payload.IsCompleted,
		})
	}
	return result, nil
}

func toWeekPlansDTO(view plan.WeekView) weekPlansDTO {
	tasks := make([]planTaskDTO, 0, len(view.Tasks))
	for _, task := range view.Tasks {
		tasks = append(tasks, toPlanTaskDTO(task))
	}
	return weekPlansDTO{
		WeekStart: apiPlanDate(view.WeekStart),
		WeekEnd:   apiPlanDate(view.WeekEnd),
		Tasks:     tasks,
	}
}

func toPlanDTO(item plan.Plan) planDTO {
	tasks := make([]planTaskDTO, 0, len(item.Tasks))
	for _, task := range item.Tasks {
		tasks = append(tasks, toPlanTaskDTO(task))
	}
	return planDTO{
		PublicID:    item.PublicID,
		Title:       item.Title,
		Description: item.Description,
		PlanType:    item.PlanType,
		StartDate:   apiPlanDate(item.StartDate),
		EndDate:     apiPlanDate(item.EndDate),
		Status:      string(item.Status),
		Source:      string(item.Source),
		IsLongTerm:  item.IsLongTerm,
		Tasks:       tasks,
		CreatedAt:   apiFormatTime(item.CreatedAt),
		UpdatedAt:   apiFormatTime(item.UpdatedAt),
	}
}

func toPlanTaskDTO(task plan.Task) planTaskDTO {
	return planTaskDTO{
		PublicID:     task.PublicID,
		PlanPublicID: task.PlanPublicID,
		Title:        task.Title,
		Date:         apiPlanDate(task.Date),
		StartTime:    task.StartTime,
		EndTime:      task.EndTime,
		Type:         task.Type,
		Note:         task.Note,
		IsCompleted:  task.IsCompleted,
		Status:       string(task.PlanStatus),
	}
}

func apiPlanDate(value time.Time) string {
	if value.IsZero() {
		return ""
	}
	return value.UTC().Format("2006-01-02")
}


