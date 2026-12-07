package httptransport

import (
	"log/slog"
	"net/http"
	"time"

	"github.com/go-chi/chi/v5"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/config"
)

const (
	defaultReadHeaderTimeout = 5 * time.Second
	defaultIdleTimeout       = 60 * time.Second
)

// HandlerFunc 是所有业务 HTTP Handler 的统一三步签名：收参 -> 调 Service -> OK。
type HandlerFunc func(*Context) error

// API 承载 chi/v5 路由器与统一的错误捕获封装。
type API struct {
	router chi.Router
	logger *slog.Logger
	clock  cognorautil.Clock
}

// NewAPI 创建挂载全局 RequestID、Panic 恢复与结构化访问日志的 API 路由器。
func NewAPI(logger *slog.Logger, clock cognorautil.Clock) *API {
	if clock == nil {
		clock = cognorautil.RealClock{}
	}
	r := chi.NewRouter()
	r.Use(RequestIDMiddleware)
	r.Use(RecoverMiddleware(logger))
	r.Use(AccessLogMiddleware(logger))
	return &API{router: r, logger: logger, clock: clock}
}

// Router 返回底层 chi.Router 供各领域模块挂载路由分组。
func (a *API) Router() chi.Router { return a.router }

// Handle 包装统一三步 HandlerFunc，将非空错误收敛到唯一出口 writeErr。
func (a *API) Handle(fn HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		c := &Context{
			w:         w,
			r:         r,
			userID:    userIDFromCtx(r.Context()),
			requestID: cognorautil.RequestIDFrom(r.Context()),
			maxBody:   maxBodyFromCtx(r.Context()),
			clock:     a.clock,
		}
		if err := fn(c); err != nil {
			writeErr(c, a.logger, err)
		}
	}
}

// NewServer 构造符合超时分层规范的 *http.Server：必设 ReadHeaderTimeout 与 IdleTimeout，
// 严禁设置全局短 WriteTimeout（避免切断持续超过 30s 的 SSE 对话流）。
func NewServer(addr string, cfg config.HTTPConfig, handler http.Handler) *http.Server {
	readHeader := cfg.ReadHeaderTimeout.Std()
	if readHeader <= 0 {
		readHeader = defaultReadHeaderTimeout
	}
	idle := cfg.IdleTimeout.Std()
	if idle <= 0 {
		idle = defaultIdleTimeout
	}
	return &http.Server{
		Addr:              addr,
		Handler:           handler,
		ReadHeaderTimeout: readHeader,
		IdleTimeout:       idle,
	}
}
