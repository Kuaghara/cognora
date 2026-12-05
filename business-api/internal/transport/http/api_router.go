package httptransport

import (
	"context"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/auth"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/photo"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
	"github.com/Kuaghara/cognora/business-api/internal/reading"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/report"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	"github.com/Kuaghara/cognora/business-api/internal/space"
	"github.com/Kuaghara/cognora/business-api/internal/user"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook"
)

const (
	// MaxPhotoJSONBytes 为承载 5 MB Base64 编码图片的 JSON 外壳上限（解码后仍严控 <= 5 MB）。
	MaxPhotoJSONBytes   int64 = 7 << 20
	defaultAuthRPS            = 5
	defaultGeneralRPS         = 20
	defaultReqTimeout         = 15 * time.Second
	defaultSSEHeartbeat       = 15 * time.Second
	defaultMinWin             = time.Minute
	defaultDayWin             = 24 * time.Hour
	defaultAIMin              = 30
	defaultOCRMin             = 10
	defaultASRMin             = 10
	defaultAIDay              = 300
)

// CostRateLimit 控制 AI / OCR / ASR 成本限流窗口与配额阈值。
type CostRateLimit struct {
	MinuteWindow time.Duration
	DayWindow    time.Duration
	AIPerMinute  int
	OCRPerMinute int
	ASRPerMinute int
	AIPerDay     int
}

// Pinger 抽象健康检查依赖的连通性探测接口（由 *database.DB 与 *redis.Client 满足）。
type Pinger interface {
	Ping(ctx context.Context) error
}

// RoutesDeps 汇总 11 个核心业务域 HTTP 路由装配所需的服务与运行参数。
type RoutesDeps struct {
	Auth                 *auth.Service
	User                 *user.Service
	Space                *space.Service
	Plan                 *plan.Service
	Photo                *photo.Service
	Recite               *recite.Service
	WrongBook            *wrongbook.Service
	Recommend            *recommendation.Service
	Report               *report.Service
	Reading              *reading.Service
	Assistant            *assistant.Service
	Verifier             security.AccessVerifier
	Redis                redis.Store
	DBPing               Pinger
	RedisPing            Pinger
	RequestTimeout       time.Duration
	SSEWriteTimeout      time.Duration
	SSEHeartbeatInterval time.Duration
	WSConfig             WSConfig
	AuthRateRPS          int
	GeneralRateRPS       int
	CostLimit            CostRateLimit
	Logger               *slog.Logger
}

type routeEnv struct {
	api        *API
	deps       RoutesDeps
	authMW     func(http.Handler) http.Handler
	dedupMW    func(http.Handler) http.Handler
	authRL     func(http.Handler) http.Handler
	genRL      func(http.Handler) http.Handler
	aiMinRL    func(http.Handler) http.Handler
	aiDayRL    func(http.Handler) http.Handler
	ocrRL      func(http.Handler) http.Handler
	asrRL      func(http.Handler) http.Handler
	asrRule    RateLimitRule
	timeoutMW  func(http.Handler) http.Handler
	jsonCapMW  func(http.Handler) http.Handler
	photoCapMW func(http.Handler) http.Handler
	logger     *slog.Logger
}

// MountBusinessRoutes 将 /healthz、/readyz 与 docs/03 §3.1-3.4 全部 11 个业务域路由挂载到路由器。
func (a *API) MountBusinessRoutes(d RoutesDeps) {
	reqTimeout := d.RequestTimeout
	if reqTimeout <= 0 {
		reqTimeout = defaultReqTimeout
	}
	authRPS := d.AuthRateRPS
	if authRPS <= 0 {
		authRPS = defaultAuthRPS
	}
	genRPS := d.GeneralRateRPS
	if genRPS <= 0 {
		genRPS = defaultGeneralRPS
	}
	logger := d.Logger
	if logger == nil {
		logger = a.logger
	}
	env := &routeEnv{
		api:     a,
		deps:    d,
		authMW:  AuthMiddleware(d.Verifier),
		dedupMW: DedupMiddleware(d.Redis, logger),
		authRL: RateLimitMiddleware(RateLimitRule{
			Store:   d.Redis,
			Bucket:  redis.BucketAI,
			WinName: "auth_sec",
			Limit:   authRPS,
			Window:  time.Second,
			Logger:  logger,
		}),
		genRL: RateLimitMiddleware(RateLimitRule{
			Store:   d.Redis,
			Bucket:  redis.BucketAI,
			WinName: "api_sec",
			Limit:   genRPS,
			Window:  time.Second,
			Logger:  logger,
		}),
		timeoutMW:  TimeoutMiddleware(reqTimeout),
		jsonCapMW:  MaxBodyMiddleware(DefaultMaxJSONBytes),
		photoCapMW: MaxBodyMiddleware(MaxPhotoJSONBytes),
		logger:     logger,
	}
	env.initCostLimits(d.CostLimit)

	r := a.Router()
	env.mountHealthRoutes(r)
	r.Route("/api", func(apiRouter chi.Router) {
		env.mountAuthRoutes(apiRouter)
		env.mountSpaceRoutes(apiRouter)
		env.mountPlanRoutes(apiRouter)
		env.mountPhotoRoutes(apiRouter)
		env.mountReciteRoutes(apiRouter)
		env.mountWrongBookRoutes(apiRouter)
		env.mountRecommendRoutes(apiRouter)
		env.mountReportRoutes(apiRouter)
		env.mountReadingRoutes(apiRouter)
		env.mountAssistantRoutes(apiRouter)
	})
}

type sseSession struct {
	mu     sync.Mutex
	writer *SSEWriter
	reqID  string
	seq    int64
	cancel context.CancelFunc
	tg     *cognorautil.TaskGroup
}

func (e *routeEnv) startSSE(c *Context) *sseSession {
	hb := e.deps.SSEHeartbeatInterval
	if hb <= 0 {
		hb = defaultSSEHeartbeat
	}
	hbCtx, cancel := context.WithCancel(c.Ctx())
	sess := &sseSession{
		writer: NewSSEWriter(c.Writer(), c.RequestID(), e.deps.SSEWriteTimeout),
		reqID:  c.RequestID(),
		cancel: cancel,
		tg:     cognorautil.NewTaskGroup(e.logger),
	}
	sess.tg.Go(hbCtx, "sse-heartbeat", func(hCtx context.Context) {
		ticker := time.NewTicker(hb)
		defer ticker.Stop()
		for {
			select {
			case <-hCtx.Done():
				return
			case <-ticker.C:
				if err := sess.sendHeartbeat(); err != nil {
					cancel()
					return
				}
			}
		}
	})
	return sess
}

func (s *sseSession) close() {
	if s.cancel != nil {
		s.cancel()
	}
	if s.tg != nil {
		s.tg.Wait()
	}
}

func (s *sseSession) sendHeartbeat() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.seq++
	return s.writer.WriteHeartbeat(s.seq)
}

func (s *sseSession) send(event string, fields map[string]any) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.seq++
	body := map[string]any{
		"event":     event,
		"requestId": s.reqID,
		"seq":       s.seq,
		"timestamp": time.Now().UTC().Format(time.RFC3339),
	}
	for k, v := range fields {
		body[k] = v
	}
	return s.writer.WriteEvent(s.seq, event, body)
}

func (s *sseSession) sendError(err error) {
	code := apperr.CodeInternal
	msg := apperr.ErrInternal.Message
	var bizErr *apperr.Error
	if asErr(err, &bizErr) {
		code = bizErr.Code
		msg = bizErr.Message
	}
	_ = s.send("error", map[string]any{
		"errorCode": strconv.Itoa(code),
		"message":   msg,
	})
}

func fmtTime(t time.Time) string {
	if t.IsZero() {
		return ""
	}
	return t.UTC().Format(time.RFC3339)
}

func nonNilStrs(vals []string) []string {
	if len(vals) == 0 {
		return []string{}
	}
	return append([]string(nil), vals...)
}

func parseQueryInt(c *Context, key string, def int) int {
	raw := strings.TrimSpace(c.Query(key))
	if raw == "" {
		return def
	}
	v, err := strconv.Atoi(raw)
	if err != nil {
		return def
	}
	return v
}

func parseYMD(raw string) (time.Time, error) {
	t, err := time.Parse("2006-01-02", strings.TrimSpace(raw))
	if err != nil {
		return time.Time{}, apperr.Invalid("日期格式必须为 yyyy-MM-dd")
	}
	return t.UTC(), nil
}

func (e *routeEnv) initCostLimits(cfg CostRateLimit) {
	minWin := cfg.MinuteWindow
	if minWin <= 0 {
		minWin = defaultMinWin
	}
	dayWin := cfg.DayWindow
	if dayWin <= 0 {
		dayWin = defaultDayWin
	}
	aiMin := cfg.AIPerMinute
	if aiMin <= 0 {
		aiMin = defaultAIMin
	}
	ocrMin := cfg.OCRPerMinute
	if ocrMin <= 0 {
		ocrMin = defaultOCRMin
	}
	asrMin := cfg.ASRPerMinute
	if asrMin <= 0 {
		asrMin = defaultASRMin
	}
	aiDay := cfg.AIPerDay
	if aiDay <= 0 {
		aiDay = defaultAIDay
	}
	e.aiMinRL = RateLimitMiddleware(RateLimitRule{
		Store: e.deps.Redis, Bucket: redis.BucketAI, WinName: "min",
		Limit: aiMin, Window: minWin, Logger: e.logger,
	})
	e.aiDayRL = RateLimitMiddleware(RateLimitRule{
		Store: e.deps.Redis, Bucket: redis.BucketAI, WinName: "day",
		Limit: aiDay, Window: dayWin, Logger: e.logger,
	})
	e.ocrRL = RateLimitMiddleware(RateLimitRule{
		Store: e.deps.Redis, Bucket: redis.BucketOCR, WinName: "min",
		Limit: ocrMin, Window: minWin, Logger: e.logger,
	})
	e.asrRule = RateLimitRule{
		Store: e.deps.Redis, Bucket: redis.BucketASR, WinName: "min",
		Limit: asrMin, Window: minWin, Logger: e.logger,
	}
	e.asrRL = RateLimitMiddleware(e.asrRule)
}

func (e *routeEnv) allowASR(ctx context.Context, userID string) error {
	r := e.asrRule
	if r.Store == nil || r.Limit <= 0 || r.Window <= 0 {
		return nil
	}
	ok, _, err := r.Store.AllowRate(ctx, r.Bucket, userID, r.WinName, r.Limit, r.Window)
	if err != nil {
		return apperr.Internal(err)
	}
	if !ok {
		return apperr.ErrRateLimited
	}
	return nil
}
