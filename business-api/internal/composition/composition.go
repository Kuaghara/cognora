// Package composition wires concrete infrastructure into domain services.
package composition

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	"github.com/Kuaghara/complection/business-api/internal/ai"
	"github.com/Kuaghara/complection/business-api/internal/approval"
	"github.com/Kuaghara/complection/business-api/internal/auth"
	"github.com/Kuaghara/complection/business-api/internal/config"
	"github.com/Kuaghara/complection/business-api/internal/idempotency"
	"github.com/Kuaghara/complection/business-api/internal/lease"
	"github.com/Kuaghara/complection/business-api/internal/photo"
	"github.com/Kuaghara/complection/business-api/internal/plan"
	"github.com/Kuaghara/complection/business-api/internal/reading"
	"github.com/Kuaghara/complection/business-api/internal/recite"
	"github.com/Kuaghara/complection/business-api/internal/recommendation"
	"github.com/Kuaghara/complection/business-api/internal/report"
	"github.com/Kuaghara/complection/business-api/internal/security"
	"github.com/Kuaghara/complection/business-api/internal/space"
	httptransport "github.com/Kuaghara/complection/business-api/internal/transport/http"
	"github.com/Kuaghara/complection/business-api/internal/wrongbook"
	"github.com/Kuaghara/complection/business-api/internal/wsticket"
)

const (
	jwtIssuer   = "zhijian-business-api"
	jwtAudience = "zhijian-mobile"
)

// Build creates the public API dependencies from already-open infrastructure.
func Build(
	db *sql.DB,
	cfg config.Config,
	jwtSecret []byte,
	aiClient *ai.Client,
) (httptransport.APIDependencies, error) {
	if db == nil {
		return httptransport.APIDependencies{}, errors.New("business database is required")
	}
	if aiClient == nil {
		return httptransport.APIDependencies{}, errors.New("AI inference client is required")
	}
	if len(jwtSecret) < security.MinimumJWTSecretBytes {
		return httptransport.APIDependencies{}, fmt.Errorf(
			"JWT signing secret must contain at least %d bytes",
			security.MinimumJWTSecretBytes,
		)
	}

	authRepository, err := auth.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	spaceRepository, err := space.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	hasher, err := security.NewBcryptPasswordHasher(security.DefaultBcryptCost)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	accessTokens, err := security.NewAccessTokenService(security.AccessTokenConfig{
		Secret:   jwtSecret,
		Issuer:   jwtIssuer,
		Audience: jwtAudience,
		TTL:      cfg.Shared.Auth.AccessTokenTTL.AsDuration(),
	}, security.SystemClock{})
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	authService, err := auth.NewService(auth.Dependencies{
		Repository:            authRepository,
		PasswordHasher:        passwordHasherAdapter{hasher: hasher},
		AccessTokenIssuer:     accessTokenIssuerAdapter{service: accessTokens, ttl: cfg.Shared.Auth.AccessTokenTTL.AsDuration()},
		RefreshTokenGenerator: auth.SecureRefreshTokenGenerator{},
		PublicIDGenerator:     auth.SecurePublicIDGenerator{},
		Clock:                 security.SystemClock{},
	}, auth.WithRefreshTokenTTL(cfg.Shared.Auth.RefreshTokenTTL.AsDuration()))
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	spaceService, err := space.NewService(spaceRepository)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	planRepository, err := plan.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	planService, err := plan.NewService(planRepository)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	ticketRepository, err := wsticket.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	ticketService, err := wsticket.NewService(
		wsticket.Dependencies{Repository: ticketRepository},
		wsticket.WithTTL(cfg.Shared.Auth.WebSocketTicketTTL.AsDuration()),
	)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	photoRepository, err := photo.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	photoProcessor, err := ai.NewPhotoProcessor(aiClient, cfg.Shared.InternalAuth.RunLeaseTTL.AsDuration())
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	photoService, err := photo.NewService(photoRepository, photoProcessor)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	reciteRepository, err := recite.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	reviewer, err := ai.NewReciteReviewer(aiClient, cfg.Shared.InternalAuth.RunLeaseTTL.AsDuration())
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	reciteService, err := recite.NewService(
		reciteRepository,
		recite.WithReviewer(reviewer),
	)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	readingRepository, err := reading.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	readingService, err := reading.NewService(readingRepository)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	wrongBookRepository, err := wrongbook.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	wrongBookService, err := wrongbook.NewService(wrongBookRepository)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	recommendationRepository, err := recommendation.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	recommendationGenerator, err := ai.NewRecommendationGenerator(
		aiClient,
		cfg.Shared.InternalAuth.RunLeaseTTL.AsDuration(),
	)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	recommendationService, err := recommendation.NewService(
		recommendationRepository,
		recommendationGenerator,
	)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	reportRepository, err := report.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	reportInterpreter, err := ai.NewReportInterpreter(
		aiClient,
		cfg.Shared.InternalAuth.RunLeaseTTL.AsDuration(),
	)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	reportService, err := report.NewService(reportRepository, reportInterpreter)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	approvalRepository, err := approval.NewMySQLRepository(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	approvalService, err := approval.NewService(approvalRepository)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	idempotencyService, err := idempotency.NewMySQLService(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}
	leaseService, err := lease.NewMySQLService(db)
	if err != nil {
		return httptransport.APIDependencies{}, err
	}

	return httptransport.APIDependencies{
		Auth:                  authService,
		Spaces:                spaceService,
		Plans:                 planService,
		Photos:                photoService,
		Recite:                reciteService,
		WrongBook:             wrongBookService,
		Recommendations:       recommendationService,
		Reports:               reportService,
		Reading:               readingService,
		Tickets:               ticketService,
		Assistant:             aiClient,
		Approvals:             approvalService,
		Inference:             aiClient,
		Idempotency:           idempotencyService,
		Leases:                leaseService,
		SSEHeartbeat:          cfg.BusinessAPI.Heartbeat.SSEInterval.AsDuration(),
		WebSocketPingInterval: cfg.BusinessAPI.Heartbeat.WebSocketPingInterval.AsDuration(),
		WebSocketPongTimeout:  cfg.BusinessAPI.Heartbeat.WebSocketPongTimeout.AsDuration(),
		RunLeaseTTL:           cfg.Shared.InternalAuth.RunLeaseTTL.AsDuration(),
		WaitingInputTTL:       cfg.Shared.Assistant.WaitingInputTTL.AsDuration(),
		WaitingApprovalTTL:    cfg.Shared.Assistant.WaitingApprovalTTL.AsDuration(),
		PendingActionTTL:      cfg.Shared.PendingActions.TTL.AsDuration(),
		AuthRateLimitRPS:      cfg.Shared.Auth.RateLimitRPS,
		AccessTokenVerifier:   accessTokens,
	}, nil
}

type passwordHasherAdapter struct {
	hasher security.PasswordHasher
}

func (a passwordHasherAdapter) Hash(password string) (string, error) {
	return a.hasher.HashPassword(password)
}

func (a passwordHasherAdapter) Verify(passwordHash, password string) (bool, error) {
	return a.hasher.VerifyPassword(password, passwordHash), nil
}

type accessTokenIssuerAdapter struct {
	service *security.AccessTokenService
	ttl     time.Duration
}

func (a accessTokenIssuerAdapter) Issue(
	_ context.Context,
	principal auth.AccessTokenPrincipal,
	_ time.Time,
) (auth.IssuedAccessToken, error) {
	issued, err := a.service.IssueAccessToken(principal.PublicID, principal.Username)
	if err != nil {
		return auth.IssuedAccessToken{}, err
	}
	return auth.IssuedAccessToken{
		Token:     issued.Token,
		ExpiresIn: int64(a.ttl.Seconds()),
	}, nil
}
