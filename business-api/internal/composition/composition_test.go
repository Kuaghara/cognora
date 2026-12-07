package composition_test

import (
	"context"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/DATA-DOG/go-sqlmock"
	"github.com/jmoiron/sqlx"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/assistant/assistantfake"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/composition"
	"github.com/Kuaghara/cognora/business-api/internal/config"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	"github.com/Kuaghara/cognora/business-api/internal/tool"
	httptransport "github.com/Kuaghara/cognora/business-api/internal/transport/http"
)

type stubCompSpaceLoader struct{}

func (stubCompSpaceLoader) LoadSpace(_ context.Context, _, _ string) (assistant.SpaceInfo, error) {
	return assistant.SpaceInfo{
		UserID: 1, SpaceID: 10, UserPublicID: "usr-1", SpacePublicID: "sp-10",
		Name: "考研空间", TemplateType: "考研", AssistantName: "知间助教",
	}, nil
}

type blockingAI struct {
	*aifake.Fake
	started chan struct{}
}

func (b *blockingAI) ExecuteTurn(ctx context.Context, _ ai.ExecuteTurnReq, _ func(ai.HarnessEvent) error) error {
	select {
	case b.started <- struct{}{}:
	default:
	}
	<-ctx.Done()
	return ctx.Err()
}

func TestBuildServicesWiresAll11DomainsAndToolGuards(t *testing.T) {
	rawDB, mock, err := sqlmock.New(sqlmock.MonitorPingsOption(true))
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = rawDB.Close() }()
	mock.ExpectPing()

	clk := cognorautil.RealClock{}
	db := database.New(sqlx.NewDb(rawDB, "mysql"))
	rCache := redisfake.New(clk)
	signer, err := security.NewAccessSigner([]byte("0123456789abcdef0123456789abcdef"), 15*time.Minute, clk)
	if err != nil {
		t.Fatal(err)
	}
	cfg := config.Config{
		BusinessAPI: config.BusinessAPIConfig{
			HTTP: config.HTTPConfig{
				ReadHeaderTimeout: config.Duration(5 * time.Second),
				IdleTimeout:       config.Duration(60 * time.Second),
			},
			Heartbeat: config.HeartbeatConfig{SSEInterval: config.Duration(15 * time.Second)},
		},
		Shared: config.SharedConfig{
			RequestTimeout: config.Duration(30 * time.Second),
			RateLimitRPS:   20,
			Auth: config.AuthConfig{
				AccessTokenTTL:  config.Duration(15 * time.Minute),
				RefreshTokenTTL: config.Duration(30 * 24 * time.Hour),
				RateLimitRPS:    5,
			},
			Assistant: config.AssistantConfig{
				WaitingInputTTL:    config.Duration(30 * time.Minute),
				WaitingApprovalTTL: config.Duration(15 * time.Minute),
				RunStream: config.RunStreamConfig{
					MergeInterval:     config.Duration(40 * time.Millisecond),
					MaxBufferBytes:    256 * 1024,
					MaxConcurrentRuns: 50,
					RetainedRunsMax:   50,
					RetainedTTL:       config.Duration(60 * time.Second),
					SSEWriteTimeout:   config.Duration(10 * time.Second),
					RunMaxDuration:    config.Duration(120 * time.Second),
					DBCommitTimeout:   config.Duration(5 * time.Second),
				},
			},
		},
	}

	svcs, err := composition.BuildServices(composition.WireDeps{
		Cfg: cfg, DB: db, Cache: rCache, AI: aifake.New(), Signer: signer, Clock: clk,
	})
	if err != nil {
		t.Fatalf("BuildServices() error = %v", err)
	}
	if svcs.User == nil || svcs.Auth == nil || svcs.Space == nil || svcs.Plan == nil ||
		svcs.Photo == nil || svcs.Recite == nil || svcs.WrongBook == nil || svcs.Recommend == nil ||
		svcs.Report == nil || svcs.Reading == nil || svcs.Assistant == nil || svcs.Tool == nil || svcs.API == nil {
		t.Fatalf("expected all 11 domains + tool + API wired")
	}

	// Verify /healthz, /readyz, /api/spaces/templates, and retired save-to-assistant 404.
	r := svcs.API.Router()
	hz := httptest.NewRecorder()
	r.ServeHTTP(hz, httptest.NewRequest(http.MethodGet, "/healthz", nil))
	if hz.Code != http.StatusOK {
		t.Fatalf("/healthz status = %d", hz.Code)
	}
	rz := httptest.NewRecorder()
	r.ServeHTTP(rz, httptest.NewRequest(http.MethodGet, "/readyz", nil))
	if rz.Code != http.StatusOK {
		t.Fatalf("/readyz status = %d body=%s", rz.Code, rz.Body.String())
	}
	tpl := httptest.NewRecorder()
	r.ServeHTTP(tpl, httptest.NewRequest(http.MethodGet, "/api/spaces/templates", nil))
	if tpl.Code != http.StatusOK || !strings.Contains(tpl.Body.String(), "考研") {
		t.Fatalf("/api/spaces/templates status = %d body=%s", tpl.Code, tpl.Body.String())
	}
	// Verify tool dispatcher rejects high-risk approval tool plan_create (4030).
	out, err := svcs.Tool.Execute(context.Background(), tool.Command{
		RequestID: "req-1", UserID: "usr-1", ToolName: "plan_create", ArgumentsJSON: "{}",
	})
	if err != nil || !out.IsError || out.ErrorCode != "4030" {
		t.Fatalf("tool.Execute(plan_create) = (%+v, %v), want IsError/4030", out, err)
	}
	if err := mock.ExpectationsWereMet(); err != nil {
		t.Fatalf("unmet expectations: %v", err)
	}
}

type sseClientResult struct {
	status int
	body   string
	err    error
}

func doLiveSSEPost(url, bearer, payload string) sseClientResult {
	req, err := http.NewRequestWithContext(context.Background(), http.MethodPost, url, strings.NewReader(payload))
	if err != nil {
		return sseClientResult{err: err}
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+bearer)
	client := &http.Client{Timeout: 5 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		return sseClientResult{err: err}
	}
	defer func() { _ = resp.Body.Close() }()
	raw, readErr := io.ReadAll(resp.Body)
	return sseClientResult{status: resp.StatusCode, body: string(raw), err: readErr}
}

func TestAppServeAndGracefulShutdownMarksRunningInterrupted(t *testing.T) {
	clk := cognorautil.RealClock{}
	logger := cognorautil.NewLogger(nil, 0)
	repo := assistantfake.New()
	rCache := redisfake.New(clk)
	signer, err := security.NewAccessSigner([]byte("0123456789abcdef0123456789abcdef"), 15*time.Minute, clk)
	if err != nil {
		t.Fatal(err)
	}
	tok, err := signer.SignAccess("usr-1")
	if err != nil {
		t.Fatal(err)
	}
	bai := &blockingAI{Fake: aifake.New(), started: make(chan struct{}, 1)}
	asvc := assistant.NewService(assistant.Deps{
		Repo: repo, Spaces: stubCompSpaceLoader{}, AI: bai, Cache: rCache, Clock: clk, Logger: logger,
	})
	api := httptransport.NewAPI(logger, clk)
	api.MountBusinessRoutes(httptransport.RoutesDeps{
		Assistant: asvc, Verifier: signer, Redis: rCache, Logger: logger,
	})
	httpLn, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	app := &composition.App{
		HTTPServer: httptransport.NewServer(httpLn.Addr().String(), config.HTTPConfig{}, api.Router()),
		Assistant:  asvc, AI: bai, Redis: rCache, Logger: logger, TG: cognorautil.NewTaskGroup(logger),
	}

	appCtx, cancelApp := context.WithCancel(context.Background())
	serveDone := make(chan error, 1)
	sseDone := make(chan sseClientResult, 1)
	tg := cognorautil.NewTaskGroup(logger)
	tg.Go(context.Background(), "app-serve", func(_ context.Context) {
		serveDone <- app.ServeListeners(appCtx, httpLn, nil)
	})

	conv, err := asvc.CreateConversation(context.Background(), "usr-1", assistant.CreateConvInput{Title: "停服验证"})
	if err != nil {
		t.Fatal(err)
	}
	streamURL := "http://" + httpLn.Addr().String() + "/api/assistant/conversations/" + conv.ID + "/messages/stream"
	tg.Go(context.Background(), "live-sse-client", func(_ context.Context) {
		sseDone <- doLiveSSEPost(streamURL, tok, `{"content":"停服前运行中","clientMessageId":"cm-app-sd"}`)
	})
	<-bai.started

	sdStart := time.Now()
	cancelApp()
	if err := <-serveDone; err != nil {
		t.Fatalf("ServeListeners shutdown error = %v", err)
	}
	if elapsed := time.Since(sdStart); elapsed >= 3*time.Second {
		t.Fatalf("shutdown deadlocked/slow: elapsed=%v, want < 3s", elapsed)
	}
	sseRes := <-sseDone
	tg.Wait()
	if sseRes.err != nil || sseRes.status != http.StatusOK ||
		!strings.Contains(sseRes.body, "event: error") || !strings.Contains(sseRes.body, `"errorCode":"5023"`) {
		t.Fatalf("live SSE shutdown result = (%d, %v) body:\n%s", sseRes.status, sseRes.err, sseRes.body)
	}

	detail, err := asvc.GetConversation(context.Background(), "usr-1", conv.ID)
	if err != nil || detail.LastRunID == nil {
		t.Fatalf("post-shutdown conv = (%+v, %v), want LastRunID", detail, err)
	}
	run, err := repo.GetRun(context.Background(), 1, *detail.LastRunID)
	if err != nil || run.Status != assistant.RunInterrupted {
		t.Fatalf("post-shutdown run = (%+v, %v), want INTERRUPTED", run, err)
	}
}
