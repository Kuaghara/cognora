package composition

import (
	"log/slog"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/auth"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/config"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/photo"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
	"github.com/Kuaghara/cognora/business-api/internal/reading"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/report"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	"github.com/Kuaghara/cognora/business-api/internal/space"
	"github.com/Kuaghara/cognora/business-api/internal/tool"
	httptransport "github.com/Kuaghara/cognora/business-api/internal/transport/http"
	"github.com/Kuaghara/cognora/business-api/internal/user"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook"
)

// Services 聚合全部 11 个业务域服务、反向工具分发器与已挂载完整路由的 HTTP API。
type Services struct {
	User      *user.Service
	Auth      *auth.Service
	Space     *space.Service
	Plan      *plan.Service
	Photo     *photo.Service
	Recite    *recite.Service
	WrongBook *wrongbook.Service
	Recommend *recommendation.Service
	Report    *report.Service
	Reading   *reading.Service
	Assistant *assistant.Service
	Tool      *tool.Service
	API       *httptransport.API
}

// WireDeps 描述构造全量领域服务与路由器所需的基础设施依赖。
type WireDeps struct {
	Cfg    config.Config
	DB     *database.DB
	Cache  redis.Store
	AI     ai.Service
	Signer *security.AccessSigner
	Clock  cognorautil.Clock
	Logger *slog.Logger
}

// BuildServices 按单向依赖顺序装配全部 11 个领域服务、7 工具反向分发器与 HTTP/SSE/WS 路由。
func BuildServices(d WireDeps) (*Services, error) {
	clk := d.Clock
	if clk == nil {
		clk = cognorautil.RealClock{}
	}
	logger := d.Logger
	if logger == nil {
		logger = slog.Default()
	}

	userRepo := user.NewMySQLRepo(d.DB)
	userSvc := user.NewService(userRepo, clk)
	spaceSvc := space.NewService(space.Deps{
		DB: d.DB, Repo: space.NewMySQLRepo(d.DB), Users: userRepo, Cache: d.Cache, Clock: clk,
	})
	authSvc := auth.NewService(auth.Deps{
		DB:          d.DB,
		Users:       userRepo,
		Tokens:      auth.NewMySQLRepo(d.DB),
		Redis:       d.Cache,
		Spaces:      spaceSvc,
		Signer:      d.Signer,
		AccessTTL:   d.Cfg.Shared.Auth.AccessTokenTTL.Std(),
		RefreshTTL:  d.Cfg.Shared.Auth.RefreshTokenTTL.Std(),
		WSTicketTTL: d.Cfg.BusinessAPI.Redis.WSTicketTTL.Std(),
		Clock:       clk,
	})
	planSvc := plan.NewService(plan.Deps{
		DB: d.DB, Repo: plan.NewMySQLRepo(d.DB), Spaces: spaceSvc, Clock: clk,
	})

	spPort := spaceAdapter{svc: spaceSvc}
	studySvcs, err := buildStudyServices(d, spPort, clk, logger)
	if err != nil {
		return nil, err
	}
	asstSvc := buildAssistantService(d, spPort, planAdapter{svc: planSvc}, clk, logger)
	toolSvc := tool.NewService(tool.Deps{
		Spaces:     spaceSvc,
		Plans:      planSvc,
		WrongBooks: studySvcs.wrongBook,
		Reports:    studySvcs.report,
		Recite:     studySvcs.recite,
		Recommends: studySvcs.recommend,
		Logger:     logger,
	})

	rl := d.Cfg.BusinessAPI.Redis.RateLimit
	api := httptransport.NewAPI(logger, clk)
	api.MountBusinessRoutes(httptransport.RoutesDeps{
		Auth:                 authSvc,
		User:                 userSvc,
		Space:                spaceSvc,
		Plan:                 planSvc,
		Photo:                studySvcs.photo,
		Recite:               studySvcs.recite,
		WrongBook:            studySvcs.wrongBook,
		Recommend:            studySvcs.recommend,
		Report:               studySvcs.report,
		Reading:              studySvcs.reading,
		Assistant:            asstSvc,
		Verifier:             d.Signer,
		Redis:                d.Cache,
		DBPing:               d.DB,
		RedisPing:            d.Cache,
		RequestTimeout:       d.Cfg.Shared.RequestTimeout.Std(),
		SSEWriteTimeout:      d.Cfg.Shared.Assistant.RunStream.SSEWriteTimeout.Std(),
		SSEHeartbeatInterval: d.Cfg.BusinessAPI.Heartbeat.SSEInterval.Std(),
		WSConfig:             httptransport.DefaultWSConfig(d.Cfg.BusinessAPI.Heartbeat),
		AuthRateRPS:          d.Cfg.Shared.Auth.RateLimitRPS,
		GeneralRateRPS:       d.Cfg.Shared.RateLimitRPS,
		CostLimit: httptransport.CostRateLimit{
			MinuteWindow: rl.MinuteWindow.Std(),
			DayWindow:    rl.DayWindow.Std(),
			AIPerMinute:  rl.AIPerMinute,
			OCRPerMinute: rl.OCRPerMinute,
			ASRPerMinute: rl.ASRPerMinute,
			AIPerDay:     rl.AIPerDay,
		},
		Logger: logger,
	})
	return &Services{
		User:      userSvc,
		Auth:      authSvc,
		Space:     spaceSvc,
		Plan:      planSvc,
		Photo:     studySvcs.photo,
		Recite:    studySvcs.recite,
		WrongBook: studySvcs.wrongBook,
		Recommend: studySvcs.recommend,
		Report:    studySvcs.report,
		Reading:   studySvcs.reading,
		Assistant: asstSvc,
		Tool:      toolSvc,
		API:       api,
	}, nil
}

type studyBundle struct {
	photo     *photo.Service
	recite    *recite.Service
	wrongBook *wrongbook.Service
	recommend *recommendation.Service
	report    *report.Service
	reading   *reading.Service
}

func buildStudyServices(
	d WireDeps,
	spPort spaceAdapter,
	clk cognorautil.Clock,
	logger *slog.Logger,
) (studyBundle, error) {
	photoRepo, err := photo.NewMySQLRepo(d.DB)
	if err != nil {
		return studyBundle{}, err
	}
	photoSvc, err := photo.NewService(photo.Deps{
		Repo: photoRepo, Spaces: spPort, Refs: d.Cache, AI: d.AI,
		Clock: clk, SessionTTL: d.Cfg.BusinessAPI.Redis.PhotoReferenceTTL.Std(), Logger: logger,
	})
	if err != nil {
		return studyBundle{}, err
	}
	reciteRepo, err := recite.NewMySQLRepo(d.DB)
	if err != nil {
		return studyBundle{}, err
	}
	reciteSvc, err := recite.NewService(recite.Deps{
		Repo: reciteRepo, Spaces: spPort, Tickets: d.Cache, AI: d.AI, Clock: clk, Logger: logger,
	})
	if err != nil {
		return studyBundle{}, err
	}
	wrongRepo, err := wrongbook.NewMySQLRepo(d.DB)
	if err != nil {
		return studyBundle{}, err
	}
	wrongSvc, err := wrongbook.NewService(wrongbook.Deps{
		Repo: wrongRepo, Spaces: spPort, AI: d.AI, Clock: clk, Logger: logger,
	})
	if err != nil {
		return studyBundle{}, err
	}
	recRepo, err := recommendation.NewMySQLRepo(d.DB, clk)
	if err != nil {
		return studyBundle{}, err
	}
	recSvc, err := recommendation.NewService(recommendation.Deps{
		Repo: recRepo, Spaces: spPort, AI: d.AI, Clock: clk,
	})
	if err != nil {
		return studyBundle{}, err
	}
	repRepo, err := report.NewMySQLRepo(d.DB)
	if err != nil {
		return studyBundle{}, err
	}
	repSvc, err := report.NewService(report.Deps{
		Repo: repRepo, Spaces: spPort, AI: d.AI, Clock: clk,
	})
	if err != nil {
		return studyBundle{}, err
	}
	readRepo, err := reading.NewMySQLRepo(d.DB, clk)
	if err != nil {
		return studyBundle{}, err
	}
	readSvc, err := reading.NewService(reading.Deps{
		Repo: readRepo, Spaces: spPort, AI: d.AI,
	})
	if err != nil {
		return studyBundle{}, err
	}
	return studyBundle{
		photo: photoSvc, recite: reciteSvc, wrongBook: wrongSvc,
		recommend: recSvc, report: repSvc, reading: readSvc,
	}, nil
}

func buildAssistantService(
	d WireDeps,
	spPort spaceAdapter,
	planPort planAdapter,
	clk cognorautil.Clock,
	logger *slog.Logger,
) *assistant.Service {
	ac := d.Cfg.Shared.Assistant
	rs := ac.RunStream
	streamCfg := assistant.StreamCfg{
		MergeInterval:      rs.MergeInterval.Std(),
		MaxBufferBytes:     rs.MaxBufferBytes,
		MaxConcurrentRuns:  rs.MaxConcurrentRuns,
		RetainedRunsMax:    rs.RetainedRunsMax,
		RetainedTTL:        rs.RetainedTTL.Std(),
		RunMaxDuration:     rs.RunMaxDuration.Std(),
		DBCommitTimeout:    rs.DBCommitTimeout.Std(),
		WaitingInputTTL:    ac.WaitingInputTTL.Std(),
		WaitingApprovalTTL: ac.WaitingApprovalTTL.Std(),
	}
	return assistant.NewService(assistant.Deps{
		DB:     d.DB,
		Repo:   assistant.NewMySQLRepo(d.DB),
		Spaces: spPort,
		Plans:  planPort,
		AI:     d.AI,
		Cache:  d.Cache,
		Cfg:    streamCfg,
		Clock:  clk,
		Logger: logger,
	})
}
