package httptransport

import (
	"encoding/json"
	"errors"
	"io"
	"strings"
	"time"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/report"
)

type interpretReportReq struct {
	WeekStart string `json:"weekStart"`
}

type featureTextReq struct {
	Scene   string `json:"scene"`
	Prompt  string `json:"prompt"`
	Context string `json:"context"`
}

func (e *routeEnv) mountReportRoutes(r chi.Router) {
	if e.deps.Report == nil {
		return
	}
	r.Group(func(rr chi.Router) {
		rr.Use(e.authMW, e.genRL, e.timeoutMW)
		rr.Get("/reports/weekly", e.api.Handle(e.handleWeeklyReport))
	})
	r.Group(func(sr chi.Router) {
		sr.Use(e.authMW, e.genRL, e.aiMinRL, e.aiDayRL, e.jsonCapMW)
		sr.Post("/reports/weekly/interpret/stream", e.api.Handle(e.handleInterpretStream))
		sr.Post("/ai/feature-text/stream", e.api.Handle(e.handleFeatureStream))
	})
}

func (e *routeEnv) handleWeeklyReport(c *Context) error {
	var ws *time.Time
	if raw := strings.TrimSpace(c.Query("weekStart")); raw != "" {
		d, err := parseYMD(raw)
		if err != nil {
			return err
		}
		ws = &d
	}
	rep, err := e.deps.Report.WeeklyAt(c.Ctx(), c.UserID(), ws)
	if err != nil {
		return err
	}
	return c.OK(rep)
}

func (e *routeEnv) handleInterpretStream(c *Context) error {
	rawStart, err := parseInterpretStart(c)
	if err != nil {
		return err
	}
	var ws *time.Time
	if rawStart != "" {
		d, err := parseYMD(rawStart)
		if err != nil {
			return err
		}
		ws = &d
	}
	sse := e.startSSE(c)
	defer sse.close()
	_ = sse.send("meta", map[string]any{"stage": "received"})

	res, err := e.deps.Report.InterpretWeekly(c.Ctx(), c.UserID(), ws, func(ev report.StreamEvent) error {
		switch ev.Event {
		case "final", "done", "error", "cancelled":
			return nil
		}
		return sse.send(ev.Event, map[string]any{
			"stage": ev.Stage,
			"field": ev.Field,
			"delta": ev.Delta,
		})
	})
	if err != nil {
		sse.sendError(err)
		return nil
	}
	if err := sse.send("final", map[string]any{"result": res}); err != nil {
		return nil
	}
	_ = sse.send("done", map[string]any{})
	return nil
}

func (e *routeEnv) handleFeatureStream(c *Context) error {
	var req featureTextReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	sse := e.startSSE(c)
	defer sse.close()
	_ = sse.send("meta", map[string]any{"stage": "received"})

	res, err := e.deps.Report.StreamFeatureText(c.Ctx(), c.UserID(), report.FeatureTextInput{
		Scene:   report.FeatureScene(strings.TrimSpace(req.Scene)),
		Prompt:  req.Prompt,
		Context: req.Context,
	}, func(ev report.StreamEvent) error {
		switch ev.Event {
		case "final", "done", "error", "cancelled":
			return nil
		}
		return sse.send(ev.Event, map[string]any{
			"stage": ev.Stage,
			"field": ev.Field,
			"delta": ev.Delta,
		})
	})
	if err != nil {
		sse.sendError(err)
		return nil
	}
	if err := sse.send("final", map[string]any{"result": res}); err != nil {
		return nil
	}
	_ = sse.send("done", map[string]any{})
	return nil
}

func parseInterpretStart(c *Context) (string, error) {
	if c.Request().Body != nil {
		var req interpretReportReq
		dec := json.NewDecoder(c.Request().Body)
		dec.DisallowUnknownFields()
		err := dec.Decode(&req)
		if err != nil && !errors.Is(err, io.EOF) {
			return "", apperr.Invalid("请求参数格式不合法")
		}
		if v := strings.TrimSpace(req.WeekStart); v != "" {
			return v, nil
		}
	}
	return strings.TrimSpace(c.Query("weekStart")), nil
}
