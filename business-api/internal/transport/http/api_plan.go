package httptransport

import (
	"strings"
	"time"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
)

func (e *routeEnv) mountPlanRoutes(r chi.Router) {
	if e.deps.Plan == nil {
		return
	}
	r.Route("/plans", func(pr chi.Router) {
		pr.Use(e.authMW, e.genRL, e.timeoutMW, e.jsonCapMW)
		pr.Get("/week", e.api.Handle(e.handleWeekPlans))
		pr.With(e.dedupMW).Post("/", e.api.Handle(e.handleCreatePlan))
		pr.With(e.dedupMW).Patch("/{planPublicId}", e.api.Handle(e.handleUpdatePlan))
		pr.Delete("/{planPublicId}", e.api.Handle(e.handleDeletePlan))
		pr.With(e.dedupMW).Patch("/tasks/{taskPublicId}", e.api.Handle(e.handleUpdateTask))
		pr.Delete("/{planPublicId}/tasks/{taskPublicId}", e.api.Handle(e.handleDeleteTask))
	})
}

func (e *routeEnv) handleWeekPlans(c *Context) error {
	var ws *time.Time
	if raw := strings.TrimSpace(c.Query("weekStart")); raw != "" {
		t, err := parseYMD(raw)
		if err != nil {
			return err
		}
		ws = &t
	}
	view, err := e.deps.Plan.Week(c.Ctx(), c.UserID(), ws)
	if err != nil {
		return err
	}
	return c.OK(toWeekDTO(view))
}

func (e *routeEnv) handleCreatePlan(c *Context) error {
	var req createPlanReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	start, err := parseYMD(req.StartDate)
	if err != nil {
		return err
	}
	end, err := parseYMD(req.EndDate)
	if err != nil {
		return err
	}
	tasks, err := toTaskInputs(req.Tasks)
	if err != nil {
		return err
	}
	var st plan.Status
	if req.Status != nil {
		st = plan.Status(strings.ToUpper(strings.TrimSpace(*req.Status)))
	}
	created, err := e.deps.Plan.CreatePlanWithTasks(c.Ctx(), c.UserID(), plan.CreateInput{
		Title:       req.Title,
		Description: req.Description,
		PlanType:    req.PlanType,
		StartDate:   start,
		EndDate:     end,
		Status:      st,
		Source:      plan.SourceManual,
		IsLongTerm:  req.IsLongTerm,
		Tasks:       tasks,
	})
	if err != nil {
		return err
	}
	return c.OK(toPlanDTO(created))
}

func (e *routeEnv) handleUpdatePlan(c *Context) error {
	var req updatePlanReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	in := plan.UpdateInput{
		Title:       req.Title,
		Description: req.Description,
		PlanType:    req.PlanType,
		IsLongTerm:  req.IsLongTerm,
	}
	if req.StartDate != nil {
		d, err := parseYMD(*req.StartDate)
		if err != nil {
			return err
		}
		in.StartDate = &d
	}
	if req.EndDate != nil {
		d, err := parseYMD(*req.EndDate)
		if err != nil {
			return err
		}
		in.EndDate = &d
	}
	if req.Status != nil {
		st := plan.Status(strings.ToUpper(strings.TrimSpace(*req.Status)))
		if !st.Valid() {
			return apperr.Invalid("计划状态不合法")
		}
		in.Status = &st
	}
	if req.Tasks != nil {
		tasks, err := toTaskInputs(*req.Tasks)
		if err != nil {
			return err
		}
		in.Tasks = &tasks
	}
	updated, err := e.deps.Plan.UpdatePlan(c.Ctx(), c.UserID(), c.Param("planPublicId"), in)
	if err != nil {
		return err
	}
	return c.OK(toPlanDTO(updated))
}

func (e *routeEnv) handleDeletePlan(c *Context) error {
	planID := c.Param("planPublicId")
	if err := e.deps.Plan.DeletePlan(c.Ctx(), c.UserID(), planID); err != nil {
		return err
	}
	return c.OK(map[string]any{"deleted": true, "publicId": planID})
}

func (e *routeEnv) handleUpdateTask(c *Context) error {
	var req updateTaskReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	taskID := c.Param("taskPublicId")
	planID := strings.TrimSpace(req.PlanPublicID)
	if planID == "" {
		resolved, err := e.deps.Plan.ResolveTaskPlan(c.Ctx(), c.UserID(), taskID)
		if err != nil {
			return err
		}
		planID = resolved
	}
	var st plan.Status
	if req.Status != nil {
		st = plan.Status(strings.ToUpper(strings.TrimSpace(*req.Status)))
	}
	completed := false
	if req.IsCompleted != nil {
		completed = *req.IsCompleted
	} else if st == plan.StatusCompleted {
		completed = true
	}
	task, err := e.deps.Plan.UpdateTaskStatus(c.Ctx(), c.UserID(), planID, taskID, completed, st)
	if err != nil {
		return err
	}
	return c.OK(toPlanTaskDTO(task))
}

func (e *routeEnv) handleDeleteTask(c *Context) error {
	err := e.deps.Plan.DeleteTask(
		c.Ctx(), c.UserID(), c.Param("planPublicId"), c.Param("taskPublicId"),
	)
	if err != nil {
		return err
	}
	return c.OK(map[string]bool{"deleted": true})
}
