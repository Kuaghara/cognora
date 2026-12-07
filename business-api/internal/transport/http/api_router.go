package httptransport

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/ai"
	"github.com/Kuaghara/complection/business-api/internal/approval"
	"github.com/Kuaghara/complection/business-api/internal/auth"
	"github.com/Kuaghara/complection/business-api/internal/idempotency"
	"github.com/Kuaghara/complection/business-api/internal/lease"
	"github.com/Kuaghara/complection/business-api/internal/observability"
	"github.com/Kuaghara/complection/business-api/internal/photo"
	"github.com/Kuaghara/complection/business-api/internal/plan"
	"github.com/Kuaghara/complection/business-api/internal/reading"
	"github.com/Kuaghara/complection/business-api/internal/recite"
	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/space"
	"github.com/Kuaghara/complection/business-api/internal/user"
)

// AuthService is the authentication boundary consumed by the HTTP API.
type AuthService interface {
	Register(ctx context.Context, input auth.RegisterInput) (auth.SessionDTO, error)
	Login(ctx context.Context, input auth.LoginInput) (auth.SessionDTO, error)
	Refresh(ctx context.Context, input auth.RefreshInput) (auth.SessionDTO, error)
	LogoutCurrent(ctx context.Context, input auth.LogoutCurrentInput) error
	LogoutAll(ctx context.Context, userPublicID string) error
	UpdateProfile(
		ctx context.Context,
		userPublicID string,
		input auth.UpdateProfileInput,
	) (user.ProfileDTO, error)
}

// AccessTokenVerifier validates a Bearer access token and returns its claims.
type AccessTokenVerifier interface {
	VerifyAccessToken(raw string) (security.AccessTokenClaims, error)
}

// APIDependencies contains the boundaries required to mount the public API.
type APIDependencies struct {
	Auth                  AuthService
	Spaces                space.Service
	Tickets               WSTicketService
	Plans                 plan.Service
	Photos                photo.Service
	Recite                recite.Service
	WrongBook             WrongBookService
	Recommendations       RecommendationService
	Reports               ReportService
	Reading               reading.Service
	Assistant             AssistantService
	Approvals             approval.Service
	Inference             ai.Inference
	Idempotency           idempotency.Service
	Leases                lease.Service
	SSEHeartbeat          time.Duration
	WebSocketPingInterval time.Duration
	WebSocketPongTimeout  time.Duration
	RunLeaseTTL           time.Duration
	WaitingInputTTL       time.Duration
	WaitingApprovalTTL    time.Duration
	PendingActionTTL      time.Duration
	AuthRateLimitRPS      int
	AuthRateLimiter       observability.RateLimiter
	AccessTokenVerifier   AccessTokenVerifier
	Security              *SecurityMiddleware
}

// API owns public HTTP route handlers. Process and infrastructure wiring stays
// outside this transport package.
type API struct {
	auth                  AuthService
	spaces                space.Service
	plans                 plan.Service
	photos                photo.Service
	recite                recite.Service
	wrongBook             WrongBookService
	recommendations       RecommendationService
	reports               ReportService
	reading               reading.Service
	assistant             AssistantService
	approvals             approval.Service
	tickets               WSTicketService
	inference             ai.Inference
	idempotency           idempotency.Service
	leases                lease.Service
	sseHeartbeat          time.Duration
	websocketPingInterval time.Duration
	websocketPongTimeout  time.Duration
	runLeaseTTL           time.Duration
	waitingInputTTL       time.Duration
	waitingApprovalTTL    time.Duration
	pendingActionTTL      time.Duration
	authRateLimiter       observability.RateLimiter
	accessTokenVerifier   AccessTokenVerifier
	security              *SecurityMiddleware
}

type apiPrincipal struct {
	UserPublicID string
}

type apiPrincipalContextKey struct{}

// NewAPIRouter composes authentication, learning-space, ticket, and study-plan
// routes with request IDs. Security middleware is optional and only wraps
// handlers after Bearer authentication succeeds.
func NewAPIRouter(dependencies APIDependencies) (http.Handler, error) {
	if dependencies.Auth == nil {
		return nil, errors.New("auth service is required")
	}
	if dependencies.Spaces == nil {
		return nil, errors.New("space service is required")
	}
	if dependencies.Tickets == nil {
		return nil, errors.New("websocket ticket service is required")
	}
	if dependencies.Plans == nil {
		return nil, errors.New("plan service is required")
	}
	if dependencies.AccessTokenVerifier == nil {
		return nil, errors.New("access token verifier is required")
	}

	websocketPingInterval := positiveDurationOr(dependencies.WebSocketPingInterval, 25*time.Second)
	websocketPongTimeout := positiveDurationOr(dependencies.WebSocketPongTimeout, 45*time.Second)
	runLeaseTTL := positiveDurationOr(dependencies.RunLeaseTTL, 10*time.Minute)
	waitingInputTTL := positiveDurationOr(dependencies.WaitingInputTTL, 30*time.Minute)
	waitingApprovalTTL := positiveDurationOr(dependencies.WaitingApprovalTTL, 15*time.Minute)
	pendingActionTTL := positiveDurationOr(dependencies.PendingActionTTL, 15*time.Minute)
	authRateLimiter := dependencies.AuthRateLimiter
	if authRateLimiter == nil {
		rate := dependencies.AuthRateLimitRPS
		if rate <= 0 {
			rate = 5
		}
		var err error
		authRateLimiter, err = observability.NewTokenBucketLimiter(observability.TokenBucketOptions{
			RatePerSecond: rate,
		})
		if err != nil {
			return nil, fmt.Errorf("create auth rate limiter: %w", err)
		}
	}

	api := &API{
		auth:                  dependencies.Auth,
		spaces:                dependencies.Spaces,
		plans:                 dependencies.Plans,
		photos:                dependencies.Photos,
		recite:                dependencies.Recite,
		wrongBook:             dependencies.WrongBook,
		recommendations:       dependencies.Recommendations,
		reports:               dependencies.Reports,
		reading:               dependencies.Reading,
		assistant:             dependencies.Assistant,
		approvals:             dependencies.Approvals,
		tickets:               dependencies.Tickets,
		inference:             dependencies.Inference,
		idempotency:           dependencies.Idempotency,
		leases:                dependencies.Leases,
		sseHeartbeat:          dependencies.SSEHeartbeat,
		websocketPingInterval: websocketPingInterval,
		websocketPongTimeout:  websocketPongTimeout,
		runLeaseTTL:           runLeaseTTL,
		waitingInputTTL:       waitingInputTTL,
		waitingApprovalTTL:    waitingApprovalTTL,
		pendingActionTTL:      pendingActionTTL,
		authRateLimiter:       authRateLimiter,
		accessTokenVerifier:   dependencies.AccessTokenVerifier,
		security:              dependencies.Security,
	}
	wsTickets := &wsTicketEndpoint{tickets: dependencies.Tickets}
	mux := http.NewServeMux()

	mux.HandleFunc("/api/auth/register", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: api.limitAnonymous(api.handleRegister),
	}))
	mux.HandleFunc("/api/auth/login", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: api.limitAnonymous(api.handleLogin),
	}))
	mux.HandleFunc("/api/auth/refresh", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: api.limitAnonymous(api.handleRefresh),
	}))
	mux.HandleFunc("/api/auth/logout", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: api.requireBearer(api.idempotent(api.handleLogout)),
	}))
	mux.HandleFunc("/api/auth/logout-all", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: api.requireBearer(api.idempotent(api.handleLogoutAll)),
	}))
	mux.HandleFunc("/api/auth/profile", apiMethods(apiMethod{
		method:  http.MethodPatch,
		handler: api.requireBearer(api.idempotent(api.handleUpdateProfile)),
	}))
	mux.HandleFunc("/api/auth/ws-ticket", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: api.requireBearer(wsTickets.handleIssue),
	}))

	mux.HandleFunc("/api/spaces/templates", apiMethods(apiMethod{
		method:  http.MethodGet,
		handler: api.handleListTemplates,
	}))
	mux.HandleFunc("/api/spaces", apiMethods(
		apiMethod{method: http.MethodGet, handler: api.requireBearer(api.handleListSpaces)},
		apiMethod{
			method:  http.MethodPost,
			handler: api.requireBearer(api.idempotent(api.handleCreateSpace)),
		},
	))
	mux.HandleFunc("/api/spaces/current", apiMethods(apiMethod{
		method:  http.MethodGet,
		handler: api.requireBearer(api.handleCurrentSpace),
	}))
	mux.HandleFunc("/api/spaces/{id}", apiMethods(
		apiMethod{
			method:  http.MethodPut,
			handler: api.requireBearer(api.idempotent(api.handleUpdateSpace)),
		},
		apiMethod{
			method:  http.MethodDelete,
			handler: api.requireBearer(api.idempotent(api.handleDeleteSpace)),
		},
	))
	mux.HandleFunc("/api/spaces/{id}/activate", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: api.requireBearer(api.idempotent(api.handleActivateSpace)),
	}))
	mux.HandleFunc("/api/spaces/{id}/countdown", apiMethods(apiMethod{
		method:  http.MethodDelete,
		handler: api.requireBearer(api.idempotent(api.handleClearSpaceCountdown)),
	}))
	mux.HandleFunc("/api/spaces/{id}/assistant-persona", apiMethods(
		apiMethod{method: http.MethodGet, handler: api.requireBearer(api.handleGetAssistantPersona)},
		apiMethod{
			method:  http.MethodPut,
			handler: api.requireBearer(api.idempotent(api.handleUpdateAssistantPersona)),
		},
	))
	mux.HandleFunc("/api/spaces/{id}/workspace-config", apiMethods(
		apiMethod{method: http.MethodGet, handler: api.requireBearer(api.handleGetWorkspaceConfig)},
		apiMethod{
			method:  http.MethodPut,
			handler: api.requireBearer(api.idempotent(api.handleUpdateWorkspaceConfig)),
		},
	))
	mux.HandleFunc("/api/spaces/{id}/feature-data/{featureCode}", apiMethods(
		apiMethod{method: http.MethodGet, handler: api.requireBearer(api.handleGetFeatureData)},
		apiMethod{
			method:  http.MethodPut,
			handler: api.requireBearer(api.idempotent(api.handlePutFeatureData)),
		},
		apiMethod{
			method:  http.MethodDelete,
			handler: api.requireBearer(api.idempotent(api.handleDeleteFeatureData)),
		},
	))
	mux.HandleFunc("/api/spaces/{id}/curated-content", apiMethods(apiMethod{
		method:  http.MethodGet,
		handler: api.requireBearer(api.handleCuratedContent),
	}))

	mux.HandleFunc("/api/plans/week", apiMethods(apiMethod{
		method:  http.MethodGet,
		handler: api.requireBearer(api.handleWeekPlans),
	}))
	mux.HandleFunc("/api/plans", apiMethods(apiMethod{
		method:  http.MethodPost,
		handler: api.requireBearer(api.idempotent(api.handleCreatePlan)),
	}))
	mux.HandleFunc("/api/plans/{planPublicId}", apiMethods(
		apiMethod{
			method:  http.MethodPatch,
			handler: api.requireBearer(api.idempotent(api.handleUpdatePlan)),
		},
		apiMethod{
			method:  http.MethodDelete,
			handler: api.requireBearer(api.idempotent(api.handleDeletePlan)),
		},
	))
	mux.HandleFunc("/api/plans/tasks/{taskPublicId}", apiMethods(apiMethod{
		method:  http.MethodPatch,
		handler: api.requireBearer(api.idempotent(api.handleUpdatePlanTask)),
	}))
	mux.HandleFunc("/api/plans/{planPublicId}/tasks/{taskPublicId}", apiMethods(apiMethod{
		method:  http.MethodDelete,
		handler: api.requireBearer(api.idempotent(api.handleDeletePlanTask)),
	}))

	api.mountPhotoReciteRoutes(mux)
	api.mountReciteWebSocket(mux)
	api.mountLearningDataRoutes(mux)
	api.mountAssistantRoutes(mux)
	api.mountReadingRoutes(mux)

	return requestIDMiddleware(mux), nil
}

type apiMethod struct {
	method  string
	handler http.HandlerFunc
}

func apiMethods(routes ...apiMethod) http.HandlerFunc {
	handlers := make(map[string]http.HandlerFunc, len(routes))
	allowed := make([]string, 0, len(routes))
	for _, route := range routes {
		handlers[route.method] = route.handler
		allowed = append(allowed, route.method)
	}
	sort.Strings(allowed)

	return func(w http.ResponseWriter, r *http.Request) {
		if handler, ok := handlers[r.Method]; ok {
			handler(w, r)
			return
		}
		w.Header().Set("Allow", strings.Join(allowed, ", "))
		apiWriteProblem(w, r, http.StatusMethodNotAllowed, apiCodeInvalid, "method not allowed")
	}
}

func (a *API) requireBearer(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		raw := strings.TrimSpace(r.Header.Get("Authorization"))
		parts := strings.Fields(raw)
		if len(parts) != 2 || !strings.EqualFold(parts[0], "Bearer") || strings.TrimSpace(parts[1]) == "" {
			apiWriteError(w, r, errUnauthenticated)
			return
		}

		claims, err := a.accessTokenVerifier.VerifyAccessToken(parts[1])
		if err != nil || strings.TrimSpace(claims.UserPublicID) == "" {
			apiWriteError(w, r, errUnauthenticated)
			return
		}

		principal := apiPrincipal{UserPublicID: strings.TrimSpace(claims.UserPublicID)}
		ctx := context.WithValue(r.Context(), apiPrincipalContextKey{}, principal)
		request := r.WithContext(ctx)
		handler := http.Handler(next)
		if a.security != nil {
			handler = a.security.Wrap(handler)
		}
		handler.ServeHTTP(w, request)
	}
}

func apiPrincipalFromContext(ctx context.Context) (apiPrincipal, bool) {
	principal, ok := ctx.Value(apiPrincipalContextKey{}).(apiPrincipal)
	return principal, ok && strings.TrimSpace(principal.UserPublicID) != ""
}

func apiActorPublicID(r *http.Request) (string, error) {
	principal, ok := apiPrincipalFromContext(r.Context())
	if !ok {
		return "", errUnauthenticated
	}
	return principal.UserPublicID, nil
}

var _ AuthService = (*auth.Service)(nil)
var _ AccessTokenVerifier = (*security.AccessTokenService)(nil)

func positiveDurationOr(value, fallback time.Duration) time.Duration {
	if value > 0 {
		return value
	}
	return fallback
}

func (a *API) limitAnonymous(next http.HandlerFunc) http.HandlerFunc {
	if a.authRateLimiter == nil {
		return next
	}
	return func(w http.ResponseWriter, r *http.Request) {
		decision := a.authRateLimiter.Allow("anonymous:" + clientIP(r))
		if decision.Allowed {
			next(w, r)
			return
		}
		retryAfterSeconds := int64((decision.RetryAfter + time.Second - 1) / time.Second)
		if retryAfterSeconds < 1 {
			retryAfterSeconds = 1
		}
		w.Header().Set("Retry-After", strconv.FormatInt(retryAfterSeconds, 10))
		apiWriteProblem(
			w,
			r,
			http.StatusTooManyRequests,
			apiCodeRateLimited,
			"rate limit exceeded",
		)
	}
}

func clientIP(r *http.Request) string {
	if r == nil {
		return "unknown"
	}
	remote := strings.TrimSpace(r.RemoteAddr)
	if host, _, err := net.SplitHostPort(remote); err == nil && strings.TrimSpace(host) != "" {
		return strings.TrimSpace(host)
	}
	if ip := net.ParseIP(strings.Trim(remote, "[]")); ip != nil {
		return ip.String()
	}
	if remote == "" {
		return "unknown"
	}
	return remote
}
