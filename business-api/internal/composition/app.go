package composition

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"time"

	"google.golang.org/grpc"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/config"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	"github.com/Kuaghara/cognora/business-api/internal/tool"
	grpctransport "github.com/Kuaghara/cognora/business-api/internal/transport/grpc"
	httptransport "github.com/Kuaghara/cognora/business-api/internal/transport/http"
	"github.com/Kuaghara/cognora/business-api/migrations"
)

const (
	defaultShutdownTimeout = 15 * time.Second
	defaultInitTimeout     = 15 * time.Second
	httpDrainGrace         = 3 * time.Second
)

// App 持有 business-api 的双协议服务端、全量领域服务与基础设施句柄，统一管控优雅停机。
type App struct {
	HTTPAddr   string
	GRPCAddr   string
	HTTPServer *http.Server
	GRPCServer *grpc.Server
	Services   *Services
	Assistant  *assistant.Service
	AI         ai.Service
	Redis      redis.Store
	DB         *database.DB
	Logger     *slog.Logger
	TG         *cognorautil.TaskGroup
}

// Run 加载配置、初始化全量依赖并阻塞运行直到收到退出信号后完成优雅停机。
func Run(ctx context.Context, cfgPath string) error {
	logger := cognorautil.NewLogger(nil, slog.LevelInfo)
	cfg, err := config.Load(cfgPath)
	if err != nil {
		logger.Error("load config failed", slog.Any("err", err))
		return err
	}
	initCtx, cancel := context.WithTimeout(ctx, defaultInitTimeout)
	defer cancel()
	app, err := NewApp(initCtx, cfg, logger)
	if err != nil {
		logger.Error("initialize business-api failed", slog.Any("err", err))
		return err
	}
	return app.StartAndWait(ctx)
}

// NewApp 按基础设施 -> 迁移 -> 凭据 -> 领域服务 -> 传输层顺序初始化完整应用，任一步失败自动逆序清理。
func NewApp(ctx context.Context, cfg config.Config, logger *slog.Logger) (*App, error) {
	if logger == nil {
		logger = cognorautil.NewLogger(nil, slog.LevelInfo)
	}
	clk := cognorautil.RealClock{}
	db, err := database.Open(ctx, database.DefaultPoolConfig(cfg.BusinessAPI.DatabaseDSN))
	if err != nil {
		return nil, fmt.Errorf("open mysql: %w", err)
	}
	var closeStack []func()
	pushClose := func(fn func()) { closeStack = append(closeStack, fn) }
	cleanup := func() {
		for i := len(closeStack) - 1; i >= 0; i-- {
			closeStack[i]()
		}
	}
	pushClose(func() { _ = db.Close() })

	applied, err := database.Migrate(ctx, db.SQLX(), migrations.Files)
	if err != nil {
		cleanup()
		return nil, fmt.Errorf("run mysql migrations: %w", err)
	}
	logger.Info("mysql migrations ready", slog.Int("applied", applied))

	cache, err := redis.NewClient(cfg.BusinessAPI.RedisURL, cfg.BusinessAPI.Redis)
	if err != nil {
		cleanup()
		return nil, fmt.Errorf("init redis: %w", err)
	}
	pushClose(func() { _ = cache.Close() })
	if err := cache.Ping(ctx); err != nil {
		cleanup()
		return nil, fmt.Errorf("ping redis: %w", err)
	}

	signer, delAuth, aiClient, err := buildSecurityAndAI(cfg, clk)
	if err != nil {
		cleanup()
		return nil, err
	}
	pushClose(func() { _ = aiClient.Close() })

	svcs, err := BuildServices(WireDeps{
		Cfg: cfg, DB: db, Cache: cache, AI: aiClient, Signer: signer, Clock: clk, Logger: logger,
	})
	if err != nil {
		cleanup()
		return nil, err
	}
	grpcSrv, err := buildGRPCServer(cfg, delAuth, db, cache, svcs.Tool, logger)
	if err != nil {
		cleanup()
		return nil, err
	}
	httpSrv := httptransport.NewServer(cfg.BusinessAPI.HTTPAddr, cfg.BusinessAPI.HTTP, svcs.API.Router())
	return &App{
		HTTPAddr:   cfg.BusinessAPI.HTTPAddr,
		GRPCAddr:   cfg.BusinessAPI.GRPCAddr,
		HTTPServer: httpSrv,
		GRPCServer: grpcSrv,
		Services:   svcs,
		Assistant:  svcs.Assistant,
		AI:         aiClient,
		Redis:      cache,
		DB:         db,
		Logger:     logger,
		TG:         cognorautil.NewTaskGroup(logger),
	}, nil
}

func buildSecurityAndAI(
	cfg config.Config,
	clk cognorautil.Clock,
) (*security.AccessSigner, *security.DelegatedAuth, *ai.Client, error) {
	signer, err := security.NewAccessSigner(
		cfg.Secrets.JWTSigningKey, cfg.Shared.Auth.AccessTokenTTL.Std(), clk,
	)
	if err != nil {
		return nil, nil, nil, fmt.Errorf("init access signer: %w", err)
	}
	delAuth, err := security.NewDelegatedAuth(security.DelegatedConfig{
		Secret:    cfg.Secrets.InternalAuthSigningKey,
		Issuer:    cfg.BusinessAPI.InternalAuth.Identity,
		Audience:  cfg.BusinessAPI.InternalAuth.PeerIdentity,
		TTL:       cfg.Shared.InternalAuth.DelegatedTokenTTL.Std(),
		ClockSkew: cfg.Shared.InternalAuth.ClockSkew.Std(),
		Clock:     clk,
	})
	if err != nil {
		return nil, nil, nil, fmt.Errorf("init delegated auth: %w", err)
	}
	clientCreds, err := security.NewClientCreds(security.MTLSConfig{
		CertPath:       cfg.Shared.InternalAuth.CertPath,
		KeyPath:        cfg.Shared.InternalAuth.KeyPath,
		CACertPath:     cfg.Shared.InternalAuth.CACertPath,
		ServerName:     cfg.BusinessAPI.InternalAuth.PeerServerName,
		ExpectedPeerCN: cfg.BusinessAPI.InternalAuth.PeerIdentity,
	})
	if err != nil {
		return nil, nil, nil, fmt.Errorf("load ai client mTLS creds: %w", err)
	}
	aiClient, err := ai.NewClient(ai.Config{
		Target:          cfg.BusinessAPI.AIServiceGRPCURL,
		Creds:           clientCreds,
		DelegatedAuth:   delAuth,
		MaxRecvMsgBytes: cfg.Shared.GRPC.MaxRecvMsgBytes,
		MaxSendMsgBytes: cfg.Shared.GRPC.MaxSendMsgBytes,
	})
	if err != nil {
		return nil, nil, nil, fmt.Errorf("init ai gRPC client: %w", err)
	}
	return signer, delAuth, aiClient, nil
}

func buildGRPCServer(
	cfg config.Config,
	delAuth *security.DelegatedAuth,
	db *database.DB,
	cache redis.Store,
	toolSvc *tool.Service,
	logger *slog.Logger,
) (*grpc.Server, error) {
	serverCreds, err := security.NewServerCreds(security.MTLSConfig{
		CertPath:       cfg.Shared.InternalAuth.CertPath,
		KeyPath:        cfg.Shared.InternalAuth.KeyPath,
		CACertPath:     cfg.Shared.InternalAuth.CACertPath,
		ExpectedPeerCN: cfg.BusinessAPI.InternalAuth.PeerIdentity,
	})
	if err != nil {
		return nil, fmt.Errorf("load gRPC server mTLS creds: %w", err)
	}
	return grpctransport.NewServer(grpctransport.Deps{
		Creds:            serverCreds,
		Logger:           logger,
		DelegatedAuth:    delAuth,
		ExpectedIssuer:   cfg.BusinessAPI.InternalAuth.PeerIdentity,
		ExpectedAudience: cfg.BusinessAPI.InternalAuth.Identity,
		RequireMTLS:      cfg.Shared.InternalAuth.MTLSEnabled,
		MaxRecvMsgBytes:  cfg.Shared.GRPC.MaxRecvMsgBytes,
		MaxSendMsgBytes:  cfg.Shared.GRPC.MaxSendMsgBytes,
		HealthCheck: func(hcCtx context.Context) error {
			if err := db.Ping(hcCtx); err != nil {
				return err
			}
			return cache.Ping(hcCtx)
		},
		ToolExecutor: toolAdapter{svc: toolSvc},
	})
}

// StartAndWait 启动 HTTP 与内部 gRPC 监听并在 ctx 取消或致命故障时执行有序优雅停机。
func (a *App) StartAndWait(ctx context.Context) error {
	httpLn, err := net.Listen("tcp", a.HTTPAddr)
	if err != nil {
		return fmt.Errorf("listen http %s: %w", a.HTTPAddr, err)
	}
	grpcLn, err := net.Listen("tcp", a.GRPCAddr)
	if err != nil {
		_ = httpLn.Close()
		return fmt.Errorf("listen grpc %s: %w", a.GRPCAddr, err)
	}
	return a.ServeListeners(ctx, httpLn, grpcLn)
}

// ServeListeners 在给定监听器上运行双协议服务并管控停机（便于单测绑定 127.0.0.1:0）。
func (a *App) ServeListeners(ctx context.Context, httpLn, grpcLn net.Listener) error {
	if a.TG == nil {
		a.TG = cognorautil.NewTaskGroup(a.Logger)
	}
	errCh := make(chan error, 2)
	if a.HTTPServer != nil && httpLn != nil {
		a.TG.Go(ctx, "http-server", func(_ context.Context) {
			a.Logger.Info("http server listening", slog.String("addr", httpLn.Addr().String()))
			if err := a.HTTPServer.Serve(httpLn); err != nil && !errors.Is(err, http.ErrServerClosed) {
				errCh <- fmt.Errorf("http serve: %w", err)
			}
		})
	}
	if a.GRPCServer != nil && grpcLn != nil {
		a.TG.Go(ctx, "grpc-server", func(_ context.Context) {
			a.Logger.Info("grpc server listening", slog.String("addr", grpcLn.Addr().String()))
			if err := a.GRPCServer.Serve(grpcLn); err != nil && !errors.Is(err, grpc.ErrServerStopped) {
				errCh <- fmt.Errorf("grpc serve: %w", err)
			}
		})
	}

	var serveErr error
	select {
	case <-ctx.Done():
		a.Logger.Info("shutdown signal received")
	case serveErr = <-errCh:
		a.Logger.Error("server exited unexpectedly", slog.Any("err", serveErr))
	}

	sdCtx, cancel := context.WithTimeout(context.Background(), defaultShutdownTimeout)
	defer cancel()
	sdErr := a.Shutdown(sdCtx)
	if serveErr != nil {
		return serveErr
	}
	return sdErr
}

// Shutdown 并发停接 HTTP 新流并停助学 Run 唤醒在途 SSE，随后排空 HTTP、停 gRPC 并逆序关连接。
func (a *App) Shutdown(ctx context.Context) error {
	var firstErr error
	recordErr := func(err error) {
		if err != nil && firstErr == nil {
			firstErr = err
		}
	}
	httpDone, httpCancel, httpTG := a.startHTTPShutdown(ctx)
	if a.Assistant != nil {
		recordErr(a.Assistant.Shutdown(ctx))
	}
	recordErr(a.finishHTTPShutdown(ctx, httpDone, httpCancel, httpTG))
	a.stopGRPCServer(ctx)
	if a.TG != nil {
		a.TG.Wait()
	}
	if a.AI != nil {
		recordErr(a.AI.Close())
	}
	if a.Redis != nil {
		recordErr(a.Redis.Close())
	}
	if a.DB != nil {
		recordErr(a.DB.Close())
	}
	return firstErr
}

func (a *App) startHTTPShutdown(ctx context.Context) (<-chan error, context.CancelFunc, *cognorautil.TaskGroup) {
	if a.HTTPServer == nil {
		return nil, nil, nil
	}
	httpCtx, cancel := context.WithCancel(ctx)
	done := make(chan error, 1)
	tg := cognorautil.NewTaskGroup(a.Logger)
	tg.Go(context.Background(), "http-shutdown", func(_ context.Context) {
		done <- a.HTTPServer.Shutdown(httpCtx)
	})
	return done, cancel, tg
}

func (a *App) finishHTTPShutdown(
	ctx context.Context,
	done <-chan error,
	cancel context.CancelFunc,
	tg *cognorautil.TaskGroup,
) error {
	if done == nil {
		return nil
	}
	defer func() {
		cancel()
		tg.Wait()
	}()
	timer := time.NewTimer(httpDrainGrace)
	defer timer.Stop()
	select {
	case err := <-done:
		if errors.Is(err, http.ErrServerClosed) {
			return nil
		}
		return err
	case <-timer.C:
		if a.Logger != nil {
			a.Logger.Warn("http shutdown drain timed out, forcing close")
		}
		cancel()
		_ = a.HTTPServer.Close()
		return nil
	case <-ctx.Done():
		cancel()
		_ = a.HTTPServer.Close()
		return ctx.Err()
	}
}

func (a *App) stopGRPCServer(ctx context.Context) {
	if a.GRPCServer == nil {
		return
	}
	stopDone := make(chan struct{})
	stopTG := cognorautil.NewTaskGroup(a.Logger)
	stopTG.Go(context.Background(), "grpc-graceful-stop", func(_ context.Context) {
		a.GRPCServer.GracefulStop()
		close(stopDone)
	})
	select {
	case <-stopDone:
		stopTG.Wait()
	case <-ctx.Done():
		a.GRPCServer.Stop()
		stopTG.Wait()
	}
}
