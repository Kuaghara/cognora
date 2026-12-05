package httptransport

import (
	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/space"
)

func (e *routeEnv) mountSpaceRoutes(r chi.Router) {
	if e.deps.Space == nil {
		return
	}
	r.Route("/spaces", func(sr chi.Router) {
		sr.With(e.genRL, e.timeoutMW).Get("/templates", e.api.Handle(e.handleSpaceTemplates))

		sr.Group(func(priv chi.Router) {
			priv.Use(e.authMW, e.genRL, e.timeoutMW, e.jsonCapMW)
			priv.Get("/", e.api.Handle(e.handleListSpaces))
			priv.With(e.dedupMW).Post("/", e.api.Handle(e.handleCreateSpace))
			priv.Get("/current", e.api.Handle(e.handleCurrentSpace))
			priv.With(e.dedupMW).Put("/{id}", e.api.Handle(e.handleUpdateSpace))
			priv.Delete("/{id}", e.api.Handle(e.handleDeleteSpace))
			priv.With(e.dedupMW).Post("/{id}/activate", e.api.Handle(e.handleActivateSpace))
			priv.Delete("/{id}/countdown", e.api.Handle(e.handleClearCountdown))
			priv.Get("/{id}/assistant-persona", e.api.Handle(e.handleGetPersona))
			priv.With(e.dedupMW).Put("/{id}/assistant-persona", e.api.Handle(e.handlePutPersona))
			priv.Get("/{id}/workspace-config", e.api.Handle(e.handleGetWorkspace))
			priv.With(e.dedupMW).Put("/{id}/workspace-config", e.api.Handle(e.handlePutWorkspace))
			priv.Get("/{id}/feature-data/{featureCode}", e.api.Handle(e.handleGetFeature))
			priv.With(e.dedupMW).Put("/{id}/feature-data/{featureCode}", e.api.Handle(e.handlePutFeature))
			priv.Delete("/{id}/feature-data/{featureCode}", e.api.Handle(e.handleDeleteFeature))
			priv.Get("/{id}/curated-content", e.api.Handle(e.handleCuratedContent))
		})
	})
}

func (e *routeEnv) handleSpaceTemplates(c *Context) error {
	return c.OK(e.deps.Space.Templates())
}

func (e *routeEnv) handleListSpaces(c *Context) error {
	items, err := e.deps.Space.List(c.Ctx(), c.UserID())
	if err != nil {
		return err
	}
	out := make([]spaceDTO, 0, len(items))
	for _, it := range items {
		out = append(out, toSpaceDTO(it))
	}
	return c.OK(out)
}

func (e *routeEnv) handleCurrentSpace(c *Context) error {
	cached, err := e.deps.Space.GetCurrentCached(c.Ctx(), c.UserID())
	if err != nil {
		return err
	}
	return c.OK(cachedSpaceDTO(cached))
}

func (e *routeEnv) handleCreateSpace(c *Context) error {
	var req createSpaceReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	td, err := parseOptYMD(req.TargetDate)
	if err != nil {
		return err
	}
	created, err := e.deps.Space.CreateAndActivate(c.Ctx(), c.UserID(), space.CreateInput{
		Name:         req.Name,
		Description:  req.Description,
		Goal:         req.Goal,
		TemplateType: req.TemplateType,
		TargetDate:   td,
	})
	if err != nil {
		return err
	}
	return c.OK(toSpaceDTO(created))
}

func (e *routeEnv) handleUpdateSpace(c *Context) error {
	var req updateSpaceReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	td, err := parseOptYMD(req.TargetDate)
	if err != nil {
		return err
	}
	updated, err := e.deps.Space.Update(c.Ctx(), c.UserID(), c.Param("id"), space.UpdateInput{
		Name:            req.Name,
		Description:     req.Description,
		Goal:            req.Goal,
		TemplateType:    req.TemplateType,
		TargetDate:      td,
		ClearTargetDate: req.ClearTargetDate,
	})
	if err != nil {
		return err
	}
	return c.OK(toSpaceDTO(updated))
}

func (e *routeEnv) handleDeleteSpace(c *Context) error {
	if err := e.deps.Space.SoftDelete(c.Ctx(), c.UserID(), c.Param("id")); err != nil {
		return err
	}
	return c.OK(map[string]bool{"deleted": true})
}

func (e *routeEnv) handleActivateSpace(c *Context) error {
	sp, err := e.deps.Space.Activate(c.Ctx(), c.UserID(), c.Param("id"))
	if err != nil {
		return err
	}
	return c.OK(toSpaceDTO(sp))
}

func (e *routeEnv) handleClearCountdown(c *Context) error {
	sp, err := e.deps.Space.ClearCountdown(c.Ctx(), c.UserID(), c.Param("id"))
	if err != nil {
		return err
	}
	return c.OK(toSpaceDTO(sp))
}

func (e *routeEnv) handleGetPersona(c *Context) error {
	p, err := e.deps.Space.GetPersona(c.Ctx(), c.UserID(), c.Param("id"))
	if err != nil {
		return err
	}
	return c.OK(toPersonaDTO(p))
}

func (e *routeEnv) handlePutPersona(c *Context) error {
	var req personaReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	p, err := e.deps.Space.UpdatePersona(c.Ctx(), c.UserID(), c.Param("id"), space.PersonaInput{
		AssistantName: req.AssistantName,
		AvatarKey:     req.AvatarKey,
		Bio:           req.Bio,
	})
	if err != nil {
		return err
	}
	return c.OK(toPersonaDTO(p))
}

func (e *routeEnv) handleGetWorkspace(c *Context) error {
	w, err := e.deps.Space.GetWorkspaceConfig(c.Ctx(), c.UserID(), c.Param("id"))
	if err != nil {
		return err
	}
	return c.OK(toWorkspaceDTO(w))
}

func (e *routeEnv) handlePutWorkspace(c *Context) error {
	var req workspaceReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	w, err := e.deps.Space.UpdateWorkspaceConfig(
		c.Ctx(), c.UserID(), c.Param("id"), req.SecondaryFeatures,
	)
	if err != nil {
		return err
	}
	return c.OK(toWorkspaceDTO(w))
}

func (e *routeEnv) handleGetFeature(c *Context) error {
	fd, err := e.deps.Space.GetFeatureData(c.Ctx(), c.UserID(), c.Param("id"), c.Param("featureCode"))
	if err != nil {
		return err
	}
	return c.OK(toFeatureDataDTO(fd))
}

func (e *routeEnv) handlePutFeature(c *Context) error {
	var req featureDataReq
	if err := c.Bind(&req); err != nil {
		return err
	}
	fd, err := e.deps.Space.PutFeatureData(
		c.Ctx(), c.UserID(), c.Param("id"), c.Param("featureCode"), req.Payload,
	)
	if err != nil {
		return err
	}
	return c.OK(toFeatureDataDTO(fd))
}

func (e *routeEnv) handleDeleteFeature(c *Context) error {
	err := e.deps.Space.DeleteFeatureData(c.Ctx(), c.UserID(), c.Param("id"), c.Param("featureCode"))
	if err != nil {
		return err
	}
	return c.OK(map[string]bool{"deleted": true})
}

func (e *routeEnv) handleCuratedContent(c *Context) error {
	items, err := e.deps.Space.ListCuratedContent(c.Ctx(), c.UserID(), c.Param("id"))
	if err != nil {
		return err
	}
	return c.OK(toCuratedDTOs(items))
}
