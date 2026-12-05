package httptransport

import (
	"strconv"
	"strings"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/reading"
)

type readingProgressReq struct {
	Anchor  string  `json:"anchor"`
	Percent float64 `json:"percent"`
}

type quickChatMsgReq struct {
	Role    string `json:"role"`
	Content string `json:"content"`
}

type quickAIReq struct {
	SelectedText string            `json:"selectedText"`
	Anchor       string            `json:"anchor"`
	Action       string            `json:"action"`
	Question     string            `json:"question"`
	Messages     []quickChatMsgReq `json:"messages"`
}

type readingMatDTO struct {
	ID              string  `json:"id"`
	Title           string  `json:"title"`
	Summary         string  `json:"summary"`
	SourceType      string  `json:"sourceType"`
	ParseStatus     string  `json:"parseStatus"`
	Version         int     `json:"version"`
	ProgressPercent float64 `json:"progressPercent"`
	UpdatedAt       string  `json:"updatedAt"`
}

type readingSecDTO struct {
	ID     string `json:"id"`
	Index  int    `json:"index"`
	PageNo int    `json:"pageNo"`
	Title  string `json:"title"`
	Text   string `json:"text"`
	Anchor string `json:"anchor"`
}

type readingContentDTO struct {
	Material readingMatDTO  `json:"material"`
	Previous *readingSecDTO `json:"previous,omitempty"`
	Current  readingSecDTO  `json:"current"`
	Next     *readingSecDTO `json:"next,omitempty"`
	Progress float64        `json:"progress"`
}

type readingProgressDTO struct {
	MaterialID string  `json:"materialId"`
	SectionID  string  `json:"sectionId"`
	Anchor     string  `json:"anchor"`
	Percent    float64 `json:"percent"`
	UpdatedAt  string  `json:"updatedAt"`
}

// mountReadingRoutes 注册只读资料、阅读进度与无状态快捷 AI 路由（严禁注册已下线的 save-to-assistant）。
func (e *routeEnv) mountReadingRoutes(r chi.Router) {
	if e.deps.Reading == nil {
		return
	}
	r.Route("/reading", func(rr chi.Router) {
		rr.Group(func(rest chi.Router) {
			rest.Use(e.authMW, e.genRL, e.timeoutMW, e.jsonCapMW)
			rest.Get("/materials", e.api.Handle(e.handleListMaterials))
			rest.Get("/materials/{id}", e.api.Handle(e.handleGetMaterial))
			rest.Get("/materials/{id}/content", e.api.Handle(e.handleGetContent))
			rest.Get("/materials/{id}/progress", e.api.Handle(e.handleGetProgress))
			rest.With(e.dedupMW).Put("/materials/{id}/progress", e.api.Handle(e.handleSaveProgress))
		})
		rr.Group(func(sr chi.Router) {
			sr.Use(e.authMW, e.genRL, e.aiMinRL, e.aiDayRL, e.jsonCapMW)
			sr.Post("/materials/{id}/quick-ai/stream", e.api.Handle(e.handleQuickAIStream))
		})
	})
}

func (e *routeEnv) handleListMaterials(c *Context) error {
	page, err := e.deps.Reading.ListMaterials(
		c.Ctx(), c.UserID(), parseQueryInt(c, "page", 1), parseQueryInt(c, "size", 20),
	)
	if err != nil {
		return err
	}
	items := make([]readingMatDTO, 0, len(page.Items))
	for _, it := range page.Items {
		items = append(items, toMatDTO(it))
	}
	return c.OK(cognorautil.Page[readingMatDTO]{
		Items:   items,
		Page:    page.Page,
		Size:    page.Size,
		Total:   page.Total,
		HasNext: page.HasNext,
	})
}

func (e *routeEnv) handleGetMaterial(c *Context) error {
	mat, err := e.deps.Reading.GetMaterial(c.Ctx(), c.UserID(), c.Param("id"))
	if err != nil {
		return err
	}
	return c.OK(toMatDTO(mat))
}

func (e *routeEnv) handleGetContent(c *Context) error {
	var idx *int
	if raw := strings.TrimSpace(c.Query("sectionIndex")); raw != "" {
		v, err := strconv.Atoi(raw)
		if err != nil {
			return apperr.Invalid("sectionIndex 必须为整数")
		}
		idx = &v
	}
	content, err := e.deps.Reading.GetContent(c.Ctx(), c.UserID(), c.Param("id"), c.Query("anchor"), idx)
	if err != nil {
		return err
	}
	out := readingContentDTO{
		Material: toMatDTO(content.Material),
		Current:  toSecDTO(content.Current),
		Progress: content.Progress,
	}
	if content.Previous != nil {
		s := toSecDTO(*content.Previous)
		out.Previous = &s
	}
	if content.Next != nil {
		s := toSecDTO(*content.Next)
		out.Next = &s
	}
	return c.OK(out)
}

func (e *routeEnv) handleGetProgress(c *Context) error {
	p, err := e.deps.Reading.GetProgress(c.Ctx(), c.UserID(), c.Param("id"))
	if err != nil {
		return err
	}
	return c.OK(readingProgressDTO{
		MaterialID: p.MaterialID,
		SectionID:  p.SectionID,
		Anchor:     p.Anchor,
		Percent:    p.Percent,
		UpdatedAt:  fmtTime(p.UpdatedAt),
	})
}

func (e *routeEnv) handleSaveProgress(c *Context) error {
	var req readingProgressReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	mat, err := e.deps.Reading.SaveProgress(c.Ctx(), c.UserID(), c.Param("id"), reading.ProgressInput{
		Anchor:  req.Anchor,
		Percent: req.Percent,
	})
	if err != nil {
		return err
	}
	return c.OK(toMatDTO(mat))
}

func (e *routeEnv) handleQuickAIStream(c *Context) error {
	var req quickAIReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	msgs := make([]reading.ChatMessage, 0, len(req.Messages))
	for _, m := range req.Messages {
		msgs = append(msgs, reading.ChatMessage{Role: m.Role, Content: m.Content})
	}
	in := reading.QuickAIInput{
		Anchor:       req.Anchor,
		SelectedText: req.SelectedText,
		Action:       reading.QuickAction(strings.ToUpper(strings.TrimSpace(req.Action))),
		Question:     req.Question,
		Messages:     msgs,
	}
	// 先校验归属、锚点与选段合法性再开 SSE 流，避免开流后才报 400/404。
	if _, err := e.deps.Reading.BuildReaderContext(
		c.Ctx(), c.UserID(), c.Param("id"), in.Anchor, in.SelectedText,
	); err != nil {
		return err
	}

	sse := e.startSSE(c)
	defer sse.close()
	_ = sse.send("meta", map[string]any{"stage": "received"})

	res, err := e.deps.Reading.StreamQuickAI(
		c.Ctx(), c.UserID(), c.Param("id"), in,
		func(ev reading.StreamEvent) error {
			switch ev.Event {
			case "final", "done", "error", "cancelled":
				return nil
			}
			return sse.send(ev.Event, map[string]any{
				"stage": ev.Stage,
				"field": ev.Field,
				"delta": ev.Delta,
			})
		},
	)
	if err != nil {
		sse.sendError(err)
		return nil
	}
	if err := sse.send("final", map[string]any{
		"reply":  res.Reply,
		"anchor": res.Anchor,
		"action": string(res.Action),
	}); err != nil {
		return nil
	}
	_ = sse.send("done", map[string]any{})
	return nil
}

func toMatDTO(m reading.Material) readingMatDTO {
	return readingMatDTO{
		ID:              m.PublicID,
		Title:           m.Title,
		Summary:         m.Summary,
		SourceType:      string(m.SourceType),
		ParseStatus:     string(m.ParseStatus),
		Version:         m.Version,
		ProgressPercent: m.ProgressPercent,
		UpdatedAt:       fmtTime(m.UpdatedAt),
	}
}

func toSecDTO(s reading.Section) readingSecDTO {
	return readingSecDTO{
		ID:     s.PublicID,
		Index:  s.Index,
		PageNo: s.PageNo,
		Title:  s.Title,
		Text:   s.Text,
		Anchor: s.Anchor,
	}
}
