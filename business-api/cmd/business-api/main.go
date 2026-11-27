package main

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"
	_ "time/tzdata"

	aiclient "github.com/Kuaghara/complection/business-api/internal/ai"
	"github.com/Kuaghara/complection/business-api/internal/composition"
	"github.com/Kuaghara/complection/business-api/internal/config"
	"github.com/Kuaghara/complection/business-api/internal/database"
	servicehealth "github.com/Kuaghara/complection/business-api/internal/health"
	"github.com/Kuaghara/complection/business-api/internal/observability"
	"github.com/Kuaghara/complection/business-api/internal/photo"
	grpctransport "github.com/Kuaghara/complection/business-api/internal/transport/grpc"
	httptransport "github.com/Kuaghara/complection/business-api/internal/transport/http"
	"google.golang.org/grpc"
)

func main() {
	logger := slog.New(slog.NewJSONHandler(os.Stdout, &slog.HandlerOptions{Level: slog.LevelInfo}))
	if err := run(logger); err != nil {
		logger.Error("business-api stopped with error", "error", err)
		os.Exit(1)
	}
}

func run(logger *slog.Logger) error {
	cfg, err := config.Load(config.Options{})
	if err != nil {
		return fmt.Errorf("load configuration: %w", err)
	}

	logger.Info("business-api starting",
		"profile", cfg.Profile,
		"http_addr", cfg.BusinessAPI.HTTPAddr,
		"grpc_addr", cfg.BusinessAPI.GRPCAddr,
		"ai_service_grpc_url", cfg.BusinessAPI.AIServiceGRPCURL,
	)

	var aiDialOptions []grpc.DialOption
	var grpcServerOptions []grpc.ServerOption
	if cfg.Shared.InternalAuth.MTLSEnabled {
		certPath, resolveErr := config.ResolveEnvironmentReference(
			cfg.Shared.InternalAuth.CertPathEnv,
			os.LookupEnv,
		)
		if resolveErr != nil {
			return fmt.Errorf("resolve mTLS certificate path: %w", resolveErr)
		}
		keyPath, resolveErr := config.ResolveEnvironmentReference(
			cfg.Shared.InternalAuth.KeyPathEnv,
			os.LookupEnv,
		)
		if resolveErr != nil {
			return fmt.Errorf("resolve mTLS key path: %w", resolveErr)
		}
		caPath, resolveErr := config.ResolveEnvironmentReference(
			cfg.Shared.InternalAuth.CACertPathEnv,
			os.LookupEnv,
		)
		if resolveErr != nil {
			return fmt.Errorf("resolve mTLS CA path: %w", resolveErr)
		}
		clientOption, optionErr := aiclient.NewMTLSDialOption(
			certPath,
			keyPath,
			caPath,
			cfg.BusinessAPI.InternalAuth.PeerServerName,
			cfg.BusinessAPI.InternalAuth.Identity,
			cfg.BusinessAPI.InternalAuth.PeerIdentity,
		)
		if optionErr != nil {
			return fmt.Errorf("configure AI client mTLS: %w", optionErr)
		}
		serverOption, optionErr := grpctransport.NewMTLSServerOption(
			certPath,
			keyPath,
			caPath,
			cfg.BusinessAPI.InternalAuth.Identity,
			cfg.BusinessAPI.InternalAuth.PeerIdentity,
		)
		if optionErr != nil {
			return fmt.Errorf("configure business gRPC mTLS: %w", optionErr)
		}
		aiDialOptions = append(aiDialOptions, clientOption)
		grpcServerOptions = append(grpcServerOptions, serverOption)
	}
	internalAuthInterceptor, err := grpctransport.NewInternalAuthUnaryInterceptor(
		[]byte(os.Getenv("INTERNAL_AUTH_SIGNING_KEY")),
		cfg.Shared.InternalAuth.ClockSkew.AsDuration(),
	)
	if err != nil {
		return fmt.Errorf("configure business gRPC internal auth: %w", err)
	}
	grpcServerOptions = append(
		grpcServerOptions,
		grpc.UnaryInterceptor(internalAuthInterceptor),
	)

	aiClient, err := aiclient.NewClient(
		cfg.BusinessAPI.AIServiceGRPCURL,
		aiDialOptions...,
	)
	if err != nil {
		return fmt.Errorf("initialize AI client: %w", err)
	}
	if err := aiClient.ConfigureInternalAuth(
		[]byte(os.Getenv("INTERNAL_AUTH_SIGNING_KEY")),
		cfg.Shared.InternalAuth.RunLeaseTTL.AsDuration(),
	); err != nil {
		return fmt.Errorf("configure internal authentication: %w", err)
	}
	defer func() {
		if closeErr := aiClient.Close(); closeErr != nil {
			logger.Warn("close AI client", "error", closeErr)
		}
	}()

	startupCtx, cancelStartup := context.WithTimeout(
		context.Background(),
		cfg.Shared.RequestTimeout.AsDuration(),
	)
	defer cancelStartup()

	db, err := database.Open(startupCtx, database.DefaultConfig(cfg.BusinessAPI.DatabaseDSNEnv))
	if err != nil {
		return fmt.Errorf("open business database: %w", err)
	}
	defer func() {
		if closeErr := db.Close(); closeErr != nil {
			logger.Warn("close business database", "error", closeErr)
		}
	}()

	migrationReport, err := database.RunMigrations(startupCtx, db)
	if err != nil {
		return fmt.Errorf("run business database migrations: %w", err)
	}
	logger.Info("business database ready",
		"migrations_applied", len(migrationReport.Applied),
		"migrations_skipped", len(migrationReport.Skipped),
	)

	photoRepository, err := photo.NewMySQLRepository(db)
	if err != nil {
		return fmt.Errorf("create photo historical migration repository: %w", err)
	}
	photoProcessor, err := aiclient.NewPhotoProcessor(aiClient, cfg.Shared.InternalAuth.RunLeaseTTL.AsDuration())
	if err != nil {
		return fmt.Errorf("create photo historical migration adapter: %w", err)
	}
	restorer, ok := photoProcessor.(photo.ReferenceRestorer)
	if !ok {
		return fmt.Errorf("photo processor does not support historical reference restoration")
	}
	historicalMigration, err := photo.NewHistoricalMigration(photoRepository, restorer)
	if err != nil {
		return fmt.Errorf("create photo historical migration: %w", err)
	}
	historicalReport, err := historicalMigration.Run(startupCtx)
	if err != nil {
		logger.Warn("photo historical migration skipped because ai-service is unreachable at startup", "error", err)
	} else {
		logger.Info("photo historical migration ready",
			"snapshots_scanned", historicalReport.SnapshotsScanned,
			"references_saved", historicalReport.ReferencesSaved,
			"tombstones", historicalReport.Tombstones,
			"problems_cleared", historicalReport.ProblemsCleared,
		)
	}
	apiDependencies, err := composition.Build(db, cfg, []byte(os.Getenv("JWT_SIGNING_KEY")), aiClient)
	if err != nil {
		return fmt.Errorf("compose public API dependencies: %w", err)
	}
	auditWriter, err := observability.NewJSONAuditWriter(os.Stdout, observability.SystemClock{})
	if err != nil {
		return fmt.Errorf("create audit writer: %w", err)
	}
	aiTimeout := cfg.Shared.RequestTimeout.AsDuration()*2 + 5*time.Second
	if streamIdle := cfg.Shared.StreamIdleTimeout.AsDuration(); streamIdle > aiTimeout {
		aiTimeout = streamIdle
	}
	securityMiddleware, err := httptransport.NewSecurityMiddleware(httptransport.SecurityMiddlewareOptions{
		RateLimitRPS:   cfg.Shared.RateLimitRPS,
		RequestTimeout: cfg.Shared.RequestTimeout.AsDuration(),
		AITimeout:      aiTimeout,
		AuditWriter:    auditWriter,
	})
	if err != nil {
		return fmt.Errorf("create security middleware: %w", err)
	}
	apiDependencies.Security = securityMiddleware
	apiRouter, err := httptransport.NewAPIRouter(apiDependencies)
	if err != nil {
		return fmt.Errorf("create public API router: %w", err)
	}

	readiness := servicehealth.NewState()
	httpServer := httptransport.NewServerWithAPI(cfg, readiness, logger, apiRouter)
	grpcServer := grpctransport.NewServerWithTools(grpctransport.ToolDependencies{
		Spaces:          apiDependencies.Spaces,
		Plans:           apiDependencies.Plans,
		Recite:          apiDependencies.Recite,
		WrongBook:       apiDependencies.WrongBook,
		Reports:         apiDependencies.Reports,
		Recommendations: apiDependencies.Recommendations,
		Approvals:       apiDependencies.Approvals,
		Leases:          apiDependencies.Leases,
		Idempotency:     apiDependencies.Idempotency,
	}, grpcServerOptions...)

	httpListener, err := net.Listen("tcp", cfg.BusinessAPI.HTTPAddr)
	if err != nil {
		return fmt.Errorf("listen HTTP on %s: %w", cfg.BusinessAPI.HTTPAddr, err)
	}
	grpcListener, err := net.Listen("tcp", cfg.BusinessAPI.GRPCAddr)
	if err != nil {
		_ = httpListener.Close()
		return fmt.Errorf("listen gRPC on %s: %w", cfg.BusinessAPI.GRPCAddr, err)
	}

	readiness.SetReady(true)
	grpcServer.SetServing(true)
	logger.Info("business-api ready")

	serveErrors := make(chan error, 2)
	go func() {
		err := httpServer.Serve(httpListener)
		if errors.Is(err, http.ErrServerClosed) {
			err = nil
		}
		serveErrors <- err
	}()
	go func() {
		serveErrors <- grpcServer.Serve(grpcListener)
	}()

	signalCtx, stopSignals := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stopSignals()

	var runErr error
	select {
	case <-signalCtx.Done():
		logger.Info("shutdown signal received")
	case err := <-serveErrors:
		if err == nil {
			runErr = errors.New("server stopped unexpectedly")
		} else {
			runErr = err
		}
		logger.Error("transport stopped", "error", runErr)
	}

	readiness.SetReady(false)
	grpcServer.SetServing(false)

	shutdownTimeout := cfg.Shared.RequestTimeout.AsDuration()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), shutdownTimeout)
	defer cancel()

	if err := httpServer.Shutdown(shutdownCtx); err != nil {
		runErr = errors.Join(runErr, fmt.Errorf("shutdown HTTP: %w", err))
	}
	if err := stopGRPC(shutdownCtx, grpcServer); err != nil {
		runErr = errors.Join(runErr, err)
	}

	logger.Info("business-api stopped")
	return runErr
}

func stopGRPC(ctx context.Context, server *grpctransport.Server) error {
	done := make(chan struct{})
	go func() {
		server.GracefulStop()
		close(done)
	}()

	select {
	case <-done:
		return nil
	case <-ctx.Done():
		server.Stop()
		select {
		case <-done:
		case <-time.After(time.Second):
		}
		return fmt.Errorf("shutdown gRPC: %w", ctx.Err())
	}
}
