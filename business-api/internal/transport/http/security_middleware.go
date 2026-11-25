package httptransport

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"io"
	"math"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/observability"
	"github.com/Kuaghara/complection/business-api/internal/util"
)

const apiCodeRateLimited = 4290

// AuditMetadata is resolved after authentication and before the handler runs.
// Empty UserPublicID means the request is not associated with an authenticated
// principal; such requests bypass the per-principal limiter.
type AuditMetadata struct {
	UserPublicID string
	SpaceID      string
	Tool         string
	Action       string
}

// AuditMetadataResolver extracts safe correlation fields from a request. It
// must not copy headers, cookies, bodies, prompts, or private content.
type AuditMetadataResolver func(*http.Request) AuditMetadata

// SecurityMiddlewareOptions injects the cross-cutting HTTP dependencies.
type SecurityMiddlewareOptions struct {
	Clock            observability.Clock
	RateLimiter      observability.RateLimiter
	RateLimitRPS     int
	RequestTimeout   time.Duration
	AITimeout        time.Duration
	AuditWriter      observability.AuditWriter
	MetadataResolver AuditMetadataResolver
}

// SecurityMiddleware applies authenticated-principal rate limiting and emits
// one structured audit record per completed request.
type SecurityMiddleware struct {
	clock            observability.Clock
	rateLimiter      observability.RateLimiter
	requestTimeout   time.Duration
	aiTimeout        time.Duration
	auditWriter      observability.AuditWriter
	metadataResolver AuditMetadataResolver
}

// NewSecurityMiddleware creates the middleware dependencies. RequestTimeout
// should come from shared.request_timeout; zero disables a deadline.
func NewSecurityMiddleware(options SecurityMiddlewareOptions) (*SecurityMiddleware, error) {
	clock := options.Clock
	if clock == nil {
		clock = observability.SystemClock{}
	}

	if options.RateLimitRPS < 0 {
		return nil, errors.New("rate limit RPS must not be negative")
	}
	if options.RequestTimeout < 0 {
		return nil, errors.New("request timeout must not be negative")
	}
	if options.AITimeout < 0 {
		return nil, errors.New("AI request timeout must not be negative")
	}

	limiter := options.RateLimiter
	if limiter == nil {
		var err error
		limiter, err = observability.NewTokenBucketLimiter(observability.TokenBucketOptions{
			RatePerSecond: options.RateLimitRPS,
			Clock:         clock,
		})
		if err != nil {
			return nil, fmt.Errorf("create rate limiter: %w", err)
		}
	}

	resolver := options.MetadataResolver
	if resolver == nil {
		resolver = defaultAuditMetadataResolver
	}

	return &SecurityMiddleware{
		clock:            clock,
		rateLimiter:      limiter,
		requestTimeout:   options.RequestTimeout,
		aiTimeout:        options.AITimeout,
		auditWriter:      options.AuditWriter,
		metadataResolver: resolver,
	}, nil
}

// Wrap decorates the next handler. The middleware should run after request ID
// creation and authentication metadata resolution.
func (m *SecurityMiddleware) Wrap(next http.Handler) http.Handler {
	if next == nil {
		next = http.NotFoundHandler()
	}

	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		startedAt := m.clock.Now()
		request := r
		if timeout := m.timeoutForRequest(r); timeout > 0 {
			ctx, cancel := context.WithTimeout(r.Context(), timeout)
			defer cancel()
			request = r.WithContext(ctx)
		}

		metadata := m.metadataResolver(request)
		decision := m.rateLimiter.Allow(metadata.UserPublicID)
		writer := &statusResponseWriter{ResponseWriter: w}

		if !decision.Allowed {
			retryAfterSeconds := int64(math.Ceil(decision.RetryAfter.Seconds()))
			if retryAfterSeconds < 1 {
				retryAfterSeconds = 1
			}
			w.Header().Set("Retry-After", strconv.FormatInt(retryAfterSeconds, 10))
			apiWriteProblem(
				writer,
				request,
				http.StatusTooManyRequests,
				apiCodeRateLimited,
				"rate limit exceeded",
			)
			m.writeAudit(request, metadata, writer.StatusCode(), startedAt, "rate_limited")
			return
		}

		next.ServeHTTP(writer, request)
		m.writeAudit(request, metadata, writer.StatusCode(), startedAt, auditResultForStatus(writer.StatusCode()))
	})
}

func (m *SecurityMiddleware) timeoutForRequest(request *http.Request) time.Duration {
	if isLongLivedRequest(request) {
		return 0
	}
	if isAIRequest(request) {
		return m.aiTimeout
	}
	return m.requestTimeout
}

func isAIRequest(request *http.Request) bool {
	if request == nil {
		return false
	}
	trimmed := strings.TrimSuffix(request.URL.Path, "/")
	switch trimmed {
	case "/api/analyze/photo/ocr",
		"/api/analyze/photo/question",
		"/api/analyze/photo/answer",
		"/api/recite/review",
		"/api/recommendations/generate",
		"/api/wrongbook/cleanup":
		return true
	default:
		return false
	}
}

func isLongLivedRequest(request *http.Request) bool {
	if request == nil {
		return false
	}
	if strings.EqualFold(request.Header.Get("Upgrade"), "websocket") ||
		strings.Contains(strings.ToLower(request.Header.Get("Accept")), "text/event-stream") {
		return true
	}
	trimmed := strings.TrimSuffix(request.URL.Path, "/")
	return strings.HasSuffix(trimmed, "/stream") || strings.HasSuffix(trimmed, "/approval")
}

func (m *SecurityMiddleware) writeAudit(
	request *http.Request,
	metadata AuditMetadata,
	status int,
	startedAt time.Time,
	result string,
) {
	if m.auditWriter == nil {
		return
	}

	completedAt := m.clock.Now()
	duration := completedAt.Sub(startedAt)
	if duration < 0 {
		duration = 0
	}
	requestID := requestIDFromRequest(request)
	if requestID == "" {
		requestID = util.NormalizeRequestID(request.Header.Get(util.RequestIDHeader))
	}

	event := observability.SanitizeAuditEvent(observability.AuditEvent{
		Timestamp:    completedAt.UTC(),
		RequestID:    requestID,
		UserPublicID: metadata.UserPublicID,
		SpaceID:      metadata.SpaceID,
		Method:       request.Method,
		Path:         request.URL.Path,
		Status:       status,
		DurationMS:   duration.Milliseconds(),
		Tool:         metadata.Tool,
		Action:       metadata.Action,
		Result:       result,
	})
	// Audit persistence must not be cancelled solely because the request
	// deadline elapsed; the event records the terminal state that was observed.
	auditContext := context.WithoutCancel(request.Context())
	_ = m.auditWriter.Write(auditContext, event)
}

func defaultAuditMetadataResolver(request *http.Request) AuditMetadata {
	principal, ok := apiPrincipalFromContext(request.Context())
	if !ok {
		return AuditMetadata{}
	}
	return AuditMetadata{UserPublicID: principal.UserPublicID}
}

func auditResultForStatus(status int) string {
	switch {
	case status == http.StatusTooManyRequests:
		return "rate_limited"
	case status >= http.StatusInternalServerError:
		return "server_error"
	case status >= http.StatusBadRequest:
		return "client_error"
	default:
		return "success"
	}
}

// statusResponseWriter records the final response status while preserving the
// optional interfaces needed by streaming and WebSocket handlers.
type statusResponseWriter struct {
	http.ResponseWriter
	status      int
	wroteHeader bool
}

func (w *statusResponseWriter) WriteHeader(status int) {
	if status >= 100 && status <= 199 && status != http.StatusSwitchingProtocols {
		w.ResponseWriter.WriteHeader(status)
		return
	}
	if w.wroteHeader {
		return
	}
	w.status = status
	w.wroteHeader = true
	w.ResponseWriter.WriteHeader(status)
}

func (w *statusResponseWriter) Write(body []byte) (int, error) {
	if !w.wroteHeader {
		w.WriteHeader(http.StatusOK)
	}
	return w.ResponseWriter.Write(body)
}

// StatusCode returns the final status, defaulting to 200 when the handler did
// not explicitly write a header or body.
func (w *statusResponseWriter) StatusCode() int {
	if w.status == 0 {
		return http.StatusOK
	}
	return w.status
}

// Unwrap supports http.ResponseController.
func (w *statusResponseWriter) Unwrap() http.ResponseWriter {
	return w.ResponseWriter
}

// Flush forwards streaming flushes.
func (w *statusResponseWriter) Flush() {
	if !w.wroteHeader {
		w.WriteHeader(http.StatusOK)
	}
	if flusher, ok := w.ResponseWriter.(http.Flusher); ok {
		flusher.Flush()
	}
}

// Hijack forwards WebSocket connection hijacking.
func (w *statusResponseWriter) Hijack() (net.Conn, *bufio.ReadWriter, error) {
	hijacker, ok := w.ResponseWriter.(http.Hijacker)
	if !ok {
		return nil, nil, errors.New("response writer does not support hijacking")
	}
	connection, readWriter, err := hijacker.Hijack()
	if err == nil && !w.wroteHeader {
		w.status = http.StatusSwitchingProtocols
		w.wroteHeader = true
	}
	return connection, readWriter, err
}

// Push forwards HTTP/2 server pushes when supported.
func (w *statusResponseWriter) Push(target string, options *http.PushOptions) error {
	pusher, ok := w.ResponseWriter.(http.Pusher)
	if !ok {
		return http.ErrNotSupported
	}
	return pusher.Push(target, options)
}

// ReadFrom preserves the underlying optimized copy path.
func (w *statusResponseWriter) ReadFrom(reader io.Reader) (int64, error) {
	if !w.wroteHeader {
		w.WriteHeader(http.StatusOK)
	}
	if readerFrom, ok := w.ResponseWriter.(io.ReaderFrom); ok {
		return readerFrom.ReadFrom(reader)
	}
	return io.Copy(w.ResponseWriter, reader)
}

var _ observability.RateLimiter = (*observability.TokenBucketLimiter)(nil)
var _ observability.AuditWriter = (*observability.JSONAuditWriter)(nil)
