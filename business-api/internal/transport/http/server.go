package httptransport

import (
	"context"
	"encoding/json"
	"log/slog"
	"net"
	"net/http"

	"github.com/Kuaghara/complection/business-api/internal/config"
	servicehealth "github.com/Kuaghara/complection/business-api/internal/health"
	"github.com/Kuaghara/complection/business-api/internal/util"
)

// Server owns the public HTTP transport.
type Server struct {
	httpServer *http.Server
}

// NewServer creates the HTTP health server without business API routes.
func NewServer(cfg config.Config, readiness *servicehealth.State, logger *slog.Logger) *Server {
	return NewServerWithAPI(cfg, readiness, logger, nil)
}

// NewServerWithAPI creates the HTTP server and optionally mounts the public API.
func NewServerWithAPI(
	cfg config.Config,
	readiness *servicehealth.State,
	logger *slog.Logger,
	apiHandler http.Handler,
) *Server {
	handler := NewHandlerWithAPI(readiness, apiHandler)
	return &Server{
		httpServer: &http.Server{
			Addr:              cfg.BusinessAPI.HTTPAddr,
			Handler:           handler,
			ReadHeaderTimeout: cfg.Shared.RequestTimeout.AsDuration(),
			IdleTimeout:       cfg.Shared.RequestTimeout.AsDuration(),
			ErrorLog:          slog.NewLogLogger(logger.Handler(), slog.LevelError),
		},
	}
}

// NewHandler exposes only health routes for focused tests.
func NewHandler(readiness *servicehealth.State) http.Handler {
	return NewHandlerWithAPI(readiness, nil)
}

// NewHandlerWithAPI mounts health routes and an optional public API handler.
func NewHandlerWithAPI(readiness *servicehealth.State, apiHandler http.Handler) http.Handler {
	mux := http.NewServeMux()
	if apiHandler != nil {
		mux.Handle("/api/", apiHandler)
	}
	mux.HandleFunc("/healthz", methodGET(func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, healthResponse{
			Status:    "ok",
			Service:   "business-api",
			RequestID: requestIDFromRequest(r),
		})
	}))
	mux.HandleFunc("/readyz", methodGET(func(w http.ResponseWriter, r *http.Request) {
		status := http.StatusOK
		state := "ready"
		if readiness == nil || !readiness.Ready() {
			status = http.StatusServiceUnavailable
			state = "not_ready"
		}
		writeJSON(w, status, healthResponse{
			Status:    state,
			Service:   "business-api",
			RequestID: requestIDFromRequest(r),
		})
	}))
	return requestIDMiddleware(mux)
}

// Addr returns the configured listen address.
func (s *Server) Addr() string {
	return s.httpServer.Addr
}

// Serve starts serving on an already-bound listener.
func (s *Server) Serve(listener net.Listener) error {
	return s.httpServer.Serve(listener)
}

// Shutdown gracefully stops the HTTP server.
func (s *Server) Shutdown(ctx context.Context) error {
	return s.httpServer.Shutdown(ctx)
}

// Close immediately closes active connections.
func (s *Server) Close() error {
	return s.httpServer.Close()
}

type healthResponse struct {
	Status    string `json:"status"`
	Service   string `json:"service"`
	RequestID string `json:"requestId,omitempty"`
}

func methodGET(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			w.Header().Set("Allow", http.MethodGet)
			writeJSON(w, http.StatusMethodNotAllowed, healthResponse{
				Status:    "method_not_allowed",
				Service:   "business-api",
				RequestID: requestIDFromRequest(r),
			})
			return
		}
		next(w, r)
	}
}

func requestIDMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requestID := util.NormalizeRequestID(r.Header.Get(util.RequestIDHeader))
		if requestID == "" {
			requestID = util.NewRequestID()
		}
		w.Header().Set(util.RequestIDHeader, requestID)
		next.ServeHTTP(w, r.WithContext(util.WithRequestID(r.Context(), requestID)))
	})
}

func requestIDFromRequest(r *http.Request) string {
	requestID, _ := util.RequestIDFromContext(r.Context())
	return requestID
}

func writeJSON(w http.ResponseWriter, status int, payload healthResponse) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}
