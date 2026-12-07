package httptransport

import (
	"strings"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
)

type createArticleReq struct {
	Title            string `json:"title"`
	Content          string `json:"content"`
	SourceType       string `json:"sourceType"`
	SourceMaterialID string `json:"sourceMaterialId"`
	SourceSectionID  string `json:"sourceSectionId"`
}

type updateArticleReq struct {
	Title   *string `json:"title"`
	Content *string `json:"content"`
}

type submitTranscriptReq struct {
	ASRText            string   `json:"asrText"`
	ASRConfidence      float64  `json:"asrConfidence"`
	LowConfidenceWords []string `json:"lowConfidenceWords"`
}

type confirmCheckReq struct {
	IdempotencyKey string `json:"idempotencyKey"`
	Confirmed      bool   `json:"confirmed"`
}

func (e *routeEnv) mountReciteRoutes(r chi.Router) {
	if e.deps.Recite == nil {
		return
	}
	// WS 背诵音频流先按客户端 IP 走 ASR 限流，再按 Redis GETDEL 一次性票据鉴权并按用户校验配额。
	r.With(e.asrRL).Get("/analyze/recite/stream", e.api.Handle(e.handleReciteWS))

	r.Group(func(sr chi.Router) {
		sr.Use(e.authMW, e.genRL, e.asrRL, e.aiMinRL, e.aiDayRL)
		sr.Post("/analyze/recite/{reciteSessionId}/result/stream", e.api.Handle(e.handleReciteStream))
	})

	r.Route("/recite", func(rr chi.Router) {
		rr.Use(e.authMW, e.genRL, e.timeoutMW, e.jsonCapMW)
		rr.Get("/articles", e.api.Handle(e.handleListArticles))
		rr.With(e.dedupMW).Post("/articles", e.api.Handle(e.handleCreateArticle))
		rr.With(e.dedupMW).Put("/articles/{id}", e.api.Handle(e.handleUpdateArticle))
		rr.Delete("/articles/{id}", e.api.Handle(e.handleDeleteArticle))
		rr.With(e.dedupMW).Post("/articles/{id}/checks", e.api.Handle(e.handleStartCheck))
		rr.Post("/checks/{sessionId}/transcript", e.api.Handle(e.handleSubmitTranscript))
		rr.With(e.aiMinRL, e.aiDayRL).Post("/checks/{sessionId}/finish", e.api.Handle(e.handleFinishCheck))
		rr.With(e.dedupMW).Post("/checks/{sessionId}/confirm", e.api.Handle(e.handleConfirmCheck))
		rr.Post("/checks/{sessionId}/cancel", e.api.Handle(e.handleCancelCheck))
	})
}

func (e *routeEnv) handleListArticles(c *Context) error {
	page, err := e.deps.Recite.ListArticles(c.Ctx(), c.UserID(), recite.ArticleFilter{
		Page: parseQueryInt(c, "page", 1),
		Size: parseQueryInt(c, "size", recite.DefaultPageSize),
	})
	if err != nil {
		return err
	}
	return c.OK(page)
}

func (e *routeEnv) handleCreateArticle(c *Context) error {
	var req createArticleReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	art, err := e.deps.Recite.CreateArticle(c.Ctx(), c.UserID(), recite.CreateArticleIn{
		Title:            req.Title,
		Content:          req.Content,
		SourceType:       recite.ArticleSource(strings.ToUpper(strings.TrimSpace(req.SourceType))),
		SourceMaterialID: req.SourceMaterialID,
		SourceSectionID:  req.SourceSectionID,
	})
	if err != nil {
		return err
	}
	return c.OK(art)
}

func (e *routeEnv) handleUpdateArticle(c *Context) error {
	var req updateArticleReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	art, err := e.deps.Recite.UpdateArticle(c.Ctx(), c.UserID(), c.Param("id"), recite.UpdateArticleIn{
		Title:   req.Title,
		Content: req.Content,
	})
	if err != nil {
		return err
	}
	return c.OK(art)
}

func (e *routeEnv) handleDeleteArticle(c *Context) error {
	if err := e.deps.Recite.DeleteArticle(c.Ctx(), c.UserID(), c.Param("id")); err != nil {
		return err
	}
	return c.OK(map[string]bool{"deleted": true})
}

func (e *routeEnv) handleStartCheck(c *Context) error {
	sess, err := e.deps.Recite.StartCheck(c.Ctx(), c.UserID(), c.Param("id"))
	if err != nil {
		return err
	}
	return c.OK(sess)
}

func (e *routeEnv) handleSubmitTranscript(c *Context) error {
	var req submitTranscriptReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	err := e.deps.Recite.SubmitTranscript(c.Ctx(), c.UserID(), c.Param("sessionId"), recite.ASRResult{
		Text:               req.ASRText,
		Confidence:         req.ASRConfidence,
		LowConfidenceWords: req.LowConfidenceWords,
	})
	if err != nil {
		return err
	}
	return c.OK(map[string]bool{"accepted": true})
}

func (e *routeEnv) handleFinishCheck(c *Context) error {
	res, err := e.deps.Recite.FinishCheck(c.Ctx(), c.UserID(), c.Param("sessionId"))
	if err != nil {
		return err
	}
	return c.OK(res)
}

func (e *routeEnv) handleReciteStream(c *Context) error {
	sid := c.Param("reciteSessionId")
	sse := e.startSSE(c)
	defer sse.close()
	_ = sse.send("meta", map[string]any{"stage": "received", "reciteSessionId": sid})

	res, err := e.deps.Recite.FinishCheckStream(c.Ctx(), c.UserID(), sid, func(ev recite.StreamEvent) error {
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

func (e *routeEnv) handleConfirmCheck(c *Context) error {
	var req confirmCheckReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	idem := strings.TrimSpace(req.IdempotencyKey)
	if idem == "" {
		idem = strings.TrimSpace(c.Header(headerIdempotency))
	}
	if idem == "" {
		idem = cognorautil.NewPublicID()
	}
	rec, err := e.deps.Recite.ConfirmCheck(c.Ctx(), c.UserID(), c.Param("sessionId"), recite.ConfirmIn{
		IdempotencyKey: idem,
		Confirmed:      req.Confirmed,
	})
	if err != nil {
		return err
	}
	return c.OK(rec)
}

func (e *routeEnv) handleCancelCheck(c *Context) error {
	if err := e.deps.Recite.CancelCheck(c.Ctx(), c.UserID(), c.Param("sessionId")); err != nil {
		return err
	}
	return c.OK(map[string]bool{"cancelled": true})
}
