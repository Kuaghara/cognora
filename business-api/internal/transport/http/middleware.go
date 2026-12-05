package httptransport

import (
	"bufio"
	"context"
	"log/slog"
	"net"
	"net/http"
	"runtime/debug"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/security"
)

type (
	userIDCtxKey  struct{}
	maxBodyCtxKey struct{}
)

const (
	headerRequestID   = "X-Request-Id"
	headerAuth        = "Authorization"
	headerIdempotency = "Idempotency-Key"
)

type statusRecorder struct {
	http.ResponseWriter
	status int
	bytes  int
}

func (r *statusRecorder) WriteHeader(code int) {
	if r.status == 0 {
		r.status = code
	}
	r.ResponseWriter.WriteHeader(code)
}

func (r *statusRecorder) Write(p []byte) (int, error) {
	if r.status == 0 {
		r.status = http.StatusOK
	}
	n, err := r.ResponseWriter.Write(p)
	r.bytes += n
	return n, err
}

// Unwrap 透出原始 http.ResponseWriter，确保 http.NewResponseController 正常工作。
func (r *statusRecorder) Unwrap() http.ResponseWriter { return r.ResponseWriter }

// Flush 实现 http.Flusher，保证经过访问日志包装的 SSE 响应可即时刷新。
func (r *statusRecorder) Flush() {
	_ = http.NewResponseController(r.ResponseWriter).Flush()
}

// Hijack 实现 http.Hijacker，保证 gorilla/websocket 在访问日志中间件下正常升级连接。
func (r *statusRecorder) Hijack() (net.Conn, *bufio.ReadWriter, error) {
	return http.NewResponseController(r.ResponseWriter).Hijack()
}

// RequestIDMiddleware 透传或生成 X-Request-Id 并写入上下文与响应头。
func RequestIDMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		reqID := strings.TrimSpace(r.Header.Get(headerRequestID))
		if reqID == "" {
			reqID = cognorautil.NewPrefixedID("req")
		}
		w.Header().Set(headerRequestID, reqID)
		ctx := cognorautil.WithRequestID(r.Context(), reqID)
		next.ServeHTTP(w, r.WithContext(ctx))
	})
}

// RecoverMiddleware 捕获 Handler panic 并输出统一 5000 响应。
func RecoverMiddleware(logger *slog.Logger) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			defer func() {
				if rec := recover(); rec != nil {
					reqID := cognorautil.RequestIDFrom(r.Context())
					if logger != nil {
						logger.Error("http handler panicked",
							slog.String("request_id", reqID),
							slog.String("path", r.URL.Path),
							slog.Any("panic", rec),
							slog.String("stack", string(debug.Stack())),
						)
					}
					c := &Context{w: w, r: r, requestID: reqID}
					writeErr(c, nil, apperr.ErrInternal)
				}
			}()
			next.ServeHTTP(w, r)
		})
	}
}

// AccessLogMiddleware 输出结构化 JSON 访问日志。
func AccessLogMiddleware(logger *slog.Logger) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			start := time.Now()
			rec := &statusRecorder{ResponseWriter: w}
			next.ServeHTTP(rec, r)
			if logger == nil {
				return
			}
			status := rec.status
			if status == 0 {
				status = http.StatusOK
			}
			logger.Info("http access",
				slog.String("request_id", cognorautil.RequestIDFrom(r.Context())),
				slog.String("method", r.Method),
				slog.String("path", r.URL.Path),
				slog.Int("status", status),
				slog.Int("bytes", rec.bytes),
				slog.Int64("duration_ms", time.Since(start).Milliseconds()),
			)
		})
	}
}

// AuthMiddleware 校验 Bearer JWT 并将用户 publicId 写入请求上下文。
func AuthMiddleware(verifier security.AccessVerifier) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			raw := strings.TrimSpace(r.Header.Get(headerAuth))
			token, ok := strings.CutPrefix(raw, "Bearer ")
			if !ok || strings.TrimSpace(token) == "" || verifier == nil {
				c := &Context{w: w, r: r, requestID: cognorautil.RequestIDFrom(r.Context())}
				writeErr(c, nil, apperr.ErrUnauthenticated)
				return
			}
			claims, err := verifier.VerifyAccess(token)
			if err != nil {
				c := &Context{w: w, r: r, requestID: cognorautil.RequestIDFrom(r.Context())}
				writeErr(c, nil, apperr.ErrUnauthenticated)
				return
			}
			ctx := context.WithValue(r.Context(), userIDCtxKey{}, claims.UserID)
			next.ServeHTTP(w, r.WithContext(ctx))
		})
	}
}

// TimeoutMiddleware 为普通非流式 REST 路由组设置请求级超时（切勿挂载到 SSE/WS 路由）。
func TimeoutMiddleware(timeout time.Duration) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if timeout <= 0 {
				next.ServeHTTP(w, r)
				return
			}
			ctx, cancel := context.WithTimeout(r.Context(), timeout)
			defer cancel()
			next.ServeHTTP(w, r.WithContext(ctx))
		})
	}
}

// MaxBodyMiddleware 为路由组显式声明请求体字节上限（如普通 1 MB / 拍照 5 MB）。
func MaxBodyMiddleware(limit int64) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if limit > 0 {
				r.Body = http.MaxBytesReader(w, r.Body, limit)
				ctx := context.WithValue(r.Context(), maxBodyCtxKey{}, limit)
				r = r.WithContext(ctx)
			}
			next.ServeHTTP(w, r)
		})
	}
}

// DedupMiddleware 基于 Redis SET NX EX 60 防重，并发重复提交返回 4092，业务失败用 Lua 释放。
func DedupMiddleware(store redis.Store, logger *slog.Logger) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			key := strings.TrimSpace(r.Header.Get(headerIdempotency))
			if key == "" || store == nil {
				next.ServeHTTP(w, r)
				return
			}
			userID := userIDFromCtx(r.Context())
			if userID == "" {
				userID = "anon"
			}
			token := cognorautil.NewPublicID()
			acquired, err := store.AcquireDedup(r.Context(), userID, key, token)
			if err != nil {
				c := &Context{w: w, r: r, requestID: cognorautil.RequestIDFrom(r.Context())}
				writeErr(c, logger, apperr.Internal(err))
				return
			}
			if !acquired {
				c := &Context{w: w, r: r, requestID: cognorautil.RequestIDFrom(r.Context())}
				writeErr(c, logger, apperr.ErrDedupConflict)
				return
			}

			rec := &statusRecorder{ResponseWriter: w}
			completed := false
			defer func() {
				if !completed || rec.status >= http.StatusBadRequest {
					relCtx, cancel := cognorautil.DetachContext(r.Context(), 2*time.Second)
					defer cancel()
					if _, relErr := store.ReleaseDedup(relCtx, userID, key, token); relErr != nil && logger != nil {
						logger.Warn("release dedup key failed",
							slog.String("request_id", cognorautil.RequestIDFrom(r.Context())),
							slog.Any("err", relErr),
						)
					}
				}
			}()
			next.ServeHTTP(rec, r)
			completed = true
		})
	}
}

// RateLimitRule 配置单条路由组的 Redis 限流策略。
type RateLimitRule struct {
	Store   redis.Store
	Bucket  redis.RateBucket
	WinName string
	Limit   int
	Window  time.Duration
	Logger  *slog.Logger
}

// RateLimitMiddleware 校验当前用户是否超过 Redis 限流窗口，超限返回 4290。
func RateLimitMiddleware(rule RateLimitRule) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if rule.Store == nil || rule.Limit <= 0 || rule.Window <= 0 {
				next.ServeHTTP(w, r)
				return
			}
			userID := userIDFromCtx(r.Context())
			if userID == "" {
				userID = clientIP(r.RemoteAddr)
			}
			allowed, _, err := rule.Store.AllowRate(
				r.Context(),
				rule.Bucket,
				userID,
				rule.WinName,
				rule.Limit,
				rule.Window,
			)
			if err != nil {
				c := &Context{w: w, r: r, requestID: cognorautil.RequestIDFrom(r.Context())}
				writeErr(c, rule.Logger, apperr.Internal(err))
				return
			}
			if !allowed {
				c := &Context{w: w, r: r, requestID: cognorautil.RequestIDFrom(r.Context())}
				writeErr(c, rule.Logger, apperr.ErrRateLimited)
				return
			}
			next.ServeHTTP(w, r)
		})
	}
}

func userIDFromCtx(ctx context.Context) string {
	val, _ := ctx.Value(userIDCtxKey{}).(string)
	return val
}

func maxBodyFromCtx(ctx context.Context) int64 {
	val, _ := ctx.Value(maxBodyCtxKey{}).(int64)
	return val
}

func clientIP(remoteAddr string) string {
	addr := strings.TrimSpace(remoteAddr)
	if host, _, err := net.SplitHostPort(addr); err == nil && host != "" {
		return host
	}
	if addr == "" {
		return "anon"
	}
	return addr
}
