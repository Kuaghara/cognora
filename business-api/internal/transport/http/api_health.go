package httptransport

import (
	"context"
	"errors"
	"time"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
)

func (e *routeEnv) mountHealthRoutes(r chi.Router) {
	r.Get("/healthz", e.api.Handle(e.handleHealthz))
	r.Get("/readyz", e.api.Handle(e.handleReadyz))
}

func (e *routeEnv) handleHealthz(c *Context) error {
	return c.OK(map[string]string{"status": "ok"})
}

func (e *routeEnv) handleReadyz(c *Context) error {
	pingCtx, cancel := context.WithTimeout(c.Ctx(), 2*time.Second)
	defer cancel()

	if e.deps.DBPing != nil {
		if err := e.deps.DBPing.Ping(pingCtx); err != nil {
			return apperr.UpstreamDown("MySQL 未就绪", err)
		}
	}
	if e.deps.RedisPing != nil {
		if err := e.deps.RedisPing.Ping(pingCtx); err != nil {
			return apperr.UpstreamDown("Redis 未就绪", err)
		}
	}
	return c.OK(map[string]string{"status": "ready"})
}

func asErr(err error, dst **apperr.Error) bool {
	return errors.As(err, dst)
}
