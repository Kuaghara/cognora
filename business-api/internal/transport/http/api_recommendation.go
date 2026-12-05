package httptransport

import (
	"strings"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/recommendation"
)

type genRecommendReq struct {
	KnowledgeTags []string `json:"knowledgeTags"`
	Count         int      `json:"count"`
	Source        string   `json:"source"`
}

type recommendItemDTO struct {
	PublicID      string   `json:"publicId"`
	GroupID       string   `json:"groupId"`
	Question      string   `json:"question"`
	AnswerText    string   `json:"answerText"`
	KnowledgeTags []string `json:"knowledgeTags"`
	Reason        string   `json:"reason"`
	Priority      int      `json:"priority"`
	Source        string   `json:"source"`
	CreatedAt     string   `json:"createdAt"`
}

type genRecommendDTO struct {
	GroupID           string             `json:"groupId"`
	Items             []recommendItemDTO `json:"items"`
	Source            string             `json:"source"`
	DeduplicatedCount int                `json:"deduplicatedCount"`
}

func (e *routeEnv) mountRecommendRoutes(r chi.Router) {
	if e.deps.Recommend == nil {
		return
	}
	r.Route("/recommendations", func(rr chi.Router) {
		rr.Use(e.authMW, e.genRL, e.timeoutMW, e.jsonCapMW)
		rr.Get("/", e.api.Handle(e.handleListRecommends))
		rr.With(e.aiMinRL, e.aiDayRL, e.dedupMW).Post("/generate", e.api.Handle(e.handleGenRecommends))
		rr.Delete("/{id}", e.api.Handle(e.handleDeleteRecommend))
	})
}

func (e *routeEnv) handleListRecommends(c *Context) error {
	items, err := e.deps.Recommend.List(c.Ctx(), c.UserID())
	if err != nil {
		return err
	}
	return c.OK(map[string]any{"items": toRecommendDTOs(items)})
}

func (e *routeEnv) handleGenRecommends(c *Context) error {
	var req genRecommendReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	res, err := e.deps.Recommend.Generate(c.Ctx(), c.UserID(), recommendation.GenerateInput{
		KnowledgeTags: req.KnowledgeTags,
		Count:         req.Count,
		Source:        recommendation.Source(strings.ToUpper(strings.TrimSpace(req.Source))),
	})
	if err != nil {
		return err
	}
	return c.OK(genRecommendDTO{
		GroupID:           res.GroupID,
		Items:             toRecommendDTOs(res.Items),
		Source:            string(res.Source),
		DeduplicatedCount: res.DeduplicatedCount,
	})
}

func (e *routeEnv) handleDeleteRecommend(c *Context) error {
	if err := e.deps.Recommend.Delete(c.Ctx(), c.UserID(), c.Param("id")); err != nil {
		return err
	}
	return c.OK(map[string]bool{"deleted": true})
}

func toRecommendDTOs(items []recommendation.Item) []recommendItemDTO {
	out := make([]recommendItemDTO, 0, len(items))
	for _, it := range items {
		out = append(out, recommendItemDTO{
			PublicID:      it.PublicID,
			GroupID:       it.GroupID,
			Question:      it.Question,
			AnswerText:    it.AnswerText,
			KnowledgeTags: nonNilStrs(it.KnowledgeTags),
			Reason:        it.Reason,
			Priority:      it.Priority,
			Source:        string(it.Source),
			CreatedAt:     fmtTime(it.CreatedAt),
		})
	}
	return out
}
