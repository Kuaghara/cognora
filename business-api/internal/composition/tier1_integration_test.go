//go:build integration

package composition_test

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
	"github.com/Kuaghara/cognora/business-api/internal/auth"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/composition"
	"github.com/Kuaghara/cognora/business-api/internal/config"
	"github.com/Kuaghara/cognora/business-api/internal/database"
	"github.com/Kuaghara/cognora/business-api/internal/photo"
	"github.com/Kuaghara/cognora/business-api/internal/plan"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/security"
	"github.com/Kuaghara/cognora/business-api/internal/space"
	httptransport "github.com/Kuaghara/cognora/business-api/internal/transport/http"
	"github.com/Kuaghara/cognora/business-api/migrations"
)

type tier1Env struct {
	db             *database.DB
	cache          *redis.Client
	redisContainer string
	clk            cognorautil.Clock
	signer         *security.AccessSigner
	aiStub         *tier1AIStub
	svcs           *composition.Services
}

type tier1AIStub struct {
	*aifake.Fake
	mu      sync.Mutex
	handler func(context.Context, ai.ExecuteTurnReq, func(ai.HarnessEvent) error) error
}

func (a *tier1AIStub) setHandler(fn func(context.Context, ai.ExecuteTurnReq, func(ai.HarnessEvent) error) error) {
	a.mu.Lock()
	a.handler = fn
	a.mu.Unlock()
}

func (a *tier1AIStub) ExecuteTurn(
	ctx context.Context,
	req ai.ExecuteTurnReq,
	onEvent func(ai.HarnessEvent) error,
) error {
	a.mu.Lock()
	h := a.handler
	a.mu.Unlock()
	if h != nil {
		return h(ctx, req, onEvent)
	}
	return a.Fake.ExecuteTurn(ctx, req, onEvent)
}

func tier1Config(retainedTTL time.Duration) config.Config {
	if retainedTTL <= 0 {
		retainedTTL = 60 * time.Second
	}
	return config.Config{
		BusinessAPI: config.BusinessAPIConfig{
			Redis: config.RedisConfig{
				KeyPrefix:              "cognora:",
				ConversationContextTTL: config.Duration(45 * time.Minute),
				PhotoReferenceTTL:      config.Duration(30 * time.Minute),
				WSTicketTTL:            config.Duration(60 * time.Second),
				UserSpaceTTL:           config.Duration(20 * time.Minute),
				DedupTTL:               config.Duration(60 * time.Second),
			},
			HTTP: config.HTTPConfig{
				ReadHeaderTimeout: config.Duration(5 * time.Second),
				IdleTimeout:       config.Duration(60 * time.Second),
			},
			Heartbeat: config.HeartbeatConfig{SSEInterval: config.Duration(15 * time.Second)},
		},
		Shared: config.SharedConfig{
			RequestTimeout: config.Duration(30 * time.Second),
			RateLimitRPS:   100,
			Auth: config.AuthConfig{
				AccessTokenTTL:  config.Duration(15 * time.Minute),
				RefreshTokenTTL: config.Duration(30 * 24 * time.Hour),
				RateLimitRPS:    100,
			},
			Assistant: config.AssistantConfig{
				WaitingInputTTL:    config.Duration(30 * time.Minute),
				WaitingApprovalTTL: config.Duration(15 * time.Minute),
				RunStream: config.RunStreamConfig{
					MergeInterval:     config.Duration(10 * time.Millisecond),
					MaxBufferBytes:    256 * 1024,
					MaxConcurrentRuns: 50,
					RetainedRunsMax:   50,
					RetainedTTL:       config.Duration(retainedTTL),
					SSEWriteTimeout:   config.Duration(10 * time.Second),
					RunMaxDuration:    config.Duration(60 * time.Second),
					DBCommitTimeout:   config.Duration(5 * time.Second),
				},
			},
		},
	}
}

func openTier1Env(t *testing.T, retainedTTL time.Duration) *tier1Env {
	t.Helper()
	dsn := strings.TrimSpace(os.Getenv("TIER1_MYSQL_DSN"))
	redisURL := strings.TrimSpace(os.Getenv("TIER1_REDIS_URL"))
	if dsn == "" || redisURL == "" {
		t.Skip("set TIER1_MYSQL_DSN and TIER1_REDIS_URL to run Tier 1 integration tests")
	}
	ctx := context.Background()
	db, err := database.Open(ctx, database.DefaultPoolConfig(dsn))
	if err != nil {
		t.Fatalf("open real mysql: %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })
	if _, err := database.Migrate(ctx, db.SQLX(), migrations.Files); err != nil {
		t.Fatalf("migrate real mysql: %v", err)
	}
	cfg := tier1Config(retainedTTL)
	cache, err := redis.NewClient(redisURL, cfg.BusinessAPI.Redis)
	if err != nil {
		t.Fatalf("init real redis: %v", err)
	}
	t.Cleanup(func() { _ = cache.Close() })
	if err := cache.Ping(ctx); err != nil {
		t.Fatalf("ping real redis: %v", err)
	}
	clk := cognorautil.RealClock{}
	signer, err := security.NewAccessSigner([]byte("0123456789abcdef0123456789abcdef"), 15*time.Minute, clk)
	if err != nil {
		t.Fatal(err)
	}
	aiStub := &tier1AIStub{Fake: aifake.New()}
	svcs, err := composition.BuildServices(composition.WireDeps{
		Cfg: cfg, DB: db, Cache: cache, AI: aiStub, Signer: signer, Clock: clk,
	})
	if err != nil {
		t.Fatalf("BuildServices: %v", err)
	}
	return &tier1Env{
		db:             db,
		cache:          cache,
		redisContainer: strings.TrimSpace(os.Getenv("TIER1_REDIS_CONTAINER")),
		clk:            clk,
		signer:         signer,
		aiStub:         aiStub,
		svcs:           svcs,
	}
}

func (e *tier1Env) createTestActor(t *testing.T, prefix string) (auth.Session, space.Space) {
	t.Helper()
	ctx := context.Background()
	uname := fmt.Sprintf("%s_%d", prefix, time.Now().UnixNano()%1_000_000_000)
	sess, err := e.svcs.Auth.Register(ctx, auth.RegisterInput{
		Username:    uname,
		Password:    "Tier1Pass!2026",
		DisplayName: "联调测试",
		DeviceID:    "dev-" + uname,
	})
	if err != nil {
		t.Fatalf("register actor: %v", err)
	}
	sp, err := e.svcs.Space.CreateAndActivate(ctx, sess.User.PublicID, space.CreateInput{
		Name:         "考研联调空间",
		TemplateType: "考研",
		Goal:         "冲刺数学",
	})
	if err != nil {
		t.Fatalf("create space: %v", err)
	}
	return sess, sp
}

func TestTier1MigrationsIdempotentAndSHA256(t *testing.T) {
	env := openTier1Env(t, 0)
	ctx := context.Background()

	applied, err := database.Migrate(ctx, env.db.SQLX(), migrations.Files)
	if err != nil || applied != 0 {
		t.Fatalf("second Migrate() = (%d, %v), want (0, nil)", applied, err)
	}

	var rows []struct {
		Filename string `db:"filename"`
		Checksum string `db:"checksum"`
	}
	q := "SELECT filename, checksum FROM schema_migrations ORDER BY filename ASC LIMIT 100"
	if err := env.db.SQLX().SelectContext(ctx, &rows, q); err != nil {
		t.Fatalf("query schema_migrations: %v", err)
	}
	if len(rows) != 30 {
		t.Fatalf("schema_migrations count = %d, want 30", len(rows))
	}
	for _, r := range rows {
		raw, readErr := migrations.Files.ReadFile(r.Filename)
		if readErr != nil {
			t.Fatalf("read embedded %s: %v", r.Filename, readErr)
		}
		if want := cognorautil.SHA256Hex(string(raw)); r.Checksum != want {
			t.Fatalf("checksum mismatch for %s: got %s, want %s", r.Filename, r.Checksum, want)
		}
	}

	retired := []string{
		"approval_grants", "run_leases", "ws_tickets",
		"idempotency_keys", "photo_reference_migration_exports",
	}
	for _, tbl := range retired {
		var cnt int
		checkQ := "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?"
		if err := env.db.SQLX().GetContext(ctx, &cnt, checkQ, tbl); err != nil {
			t.Fatalf("check retired table %s: %v", tbl, err)
		}
		if cnt != 0 {
			t.Fatalf("retired table %s must not exist in cognora DB", tbl)
		}
	}
}

func TestTier1ConcurrentApprovalAndAtomicRollback(t *testing.T) {
	env := openTier1Env(t, 0)
	ctx := context.Background()
	sess, sp := env.createTestActor(t, "t1appr")
	actor := sess.User.PublicID

	// 1. Concurrent approval dedup: only 1 of 2 goroutines commits plan + EXECUTED.
	convID, runID := prepareWaitingApproval(t, env, actor, "并发审批")
	var (
		okCount, errCount atomic.Int32
		errMu             sync.Mutex
		errs              []error
	)
	gate := make(chan struct{})
	tg := cognorautil.NewTaskGroup(nil)
	for i := 0; i < 2; i++ {
		idx := i
		tg.Go(ctx, fmt.Sprintf("approve-%d", idx), func(gCtx context.Context) {
			<-gate
			h, err := env.svcs.Assistant.ResolveApproval(gCtx, actor, convID, runID, assistant.ApproveInput{
				Decision:   assistant.ActionApprove,
				SequenceNo: 1,
				RequestID:  cognorautil.NewPrefixedID("req"),
			})
			if err != nil {
				errMu.Lock()
				errs = append(errs, err)
				errMu.Unlock()
				errCount.Add(1)
				return
			}
			_ = h.Stream(gCtx, func(_ assistant.StreamEvent) error { return nil })
			okCount.Add(1)
		})
	}
	close(gate)
	tg.Wait()
	if okCount.Load() != 1 || errCount.Load() != 1 {
		t.Fatalf("concurrent approval ok=%d err=%d errs=%v, want 1 and 1", okCount.Load(), errCount.Load(), errs)
	}
	if !errors.Is(errs[0], assistant.ErrInvalidRunState) {
		t.Fatalf("concurrent approval loser err = %v, want ErrInvalidRunState", errs[0])
	}
	if cnt := countSpacePlans(t, env.db, sp.ID); cnt != 1 {
		t.Fatalf("expected exactly 1 study_plan created, got %d", cnt)
	}
	if tcnt := countSpaceTasks(t, env.db, sp.ID); tcnt == 0 {
		t.Fatalf("expected plan_tasks created for approved plan, got 0")
	}
	if st := loadActionStatus(t, env.db, runID, 1); st != string(assistant.PendingConsumed) {
		t.Fatalf("pending action status = %q, want CONSUMED", st)
	}

	// 2. Atomic rollback: failure after plan write rolls back BOTH study_plans/plan_tasks and pending action.
	verifyApprovalAtomicRollback(t, env, actor, sp.ID)
}

func prepareWaitingApproval(t *testing.T, env *tier1Env, actor, title string) (string, string) {
	t.Helper()
	ctx := context.Background()
	env.aiStub.setHandler(func(_ context.Context, req ai.ExecuteTurnReq, onEv func(ai.HarnessEvent) error) error {
		if req.TurnMode == ai.TurnNewMessage {
			return onEv(ai.HarnessEvent{
				Event: "input_required", Field: "APPROVAL",
				ResultJSON: `{"kind":"APPROVAL","toolName":"plan_generate","arguments":{"goal":"高数","dateRange":3}}`,
			})
		}
		return onEv(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"计划审批已落地"}`})
	})
	conv, err := env.svcs.Assistant.CreateConversation(ctx, actor, assistant.CreateConvInput{Title: title})
	if err != nil {
		t.Fatalf("create conv: %v", err)
	}
	h, err := env.svcs.Assistant.SendMessage(ctx, actor, conv.ID, assistant.SendMsgInput{
		Content: "请帮我生成3天高数计划", ClientMessageID: cognorautil.NewPublicID(),
	})
	if err != nil {
		t.Fatalf("send msg: %v", err)
	}
	_ = h.Stream(ctx, func(_ assistant.StreamEvent) error { return nil })
	return conv.ID, h.RunID
}

type failingPlanAdapter struct {
	svc *plan.Service
}

func (f failingPlanAdapter) CreateApprovedPlan(
	ctx context.Context,
	actor string,
	in assistant.ApprovedPlanInput,
) (assistant.ApprovedPlanResult, error) {
	tasks := make([]plan.TaskInput, 0, len(in.Tasks))
	for _, tk := range in.Tasks {
		tasks = append(tasks, plan.TaskInput{
			Title: tk.Title, Date: tk.Date, StartTime: tk.StartTime, EndTime: tk.EndTime,
			DurationMinutes: tk.DurationMinutes, Type: tk.Type, Note: tk.Note,
		})
	}
	if _, err := f.svc.CreatePlanWithTasks(ctx, actor, plan.CreateInput{
		Title: in.Title, Description: in.Description, PlanType: in.PlanType,
		StartDate: in.StartDate, EndDate: in.EndDate, Source: plan.SourceAI, Tasks: tasks,
	}); err != nil {
		return assistant.ApprovedPlanResult{}, err
	}
	return assistant.ApprovedPlanResult{}, errors.New("injected tx rollback after plan insert")
}

func (f failingPlanAdapter) DeleteApprovedPlan(_ context.Context, _, _ string) error { return nil }
func (f failingPlanAdapter) PreviewDeletePlan(_ context.Context, _, id string) (assistant.PlanDeleteInfo, error) {
	return assistant.PlanDeleteInfo{PlanPublicID: id}, nil
}

type tier1SpaceLoader struct {
	svc *space.Service
}

func (l tier1SpaceLoader) LoadSpace(ctx context.Context, actor, spaceID string) (assistant.SpaceInfo, error) {
	res, err := l.svc.ResolveSpace(ctx, actor, spaceID)
	if err != nil {
		return assistant.SpaceInfo{}, err
	}
	return assistant.SpaceInfo{
		UserID: res.UserID, SpaceID: res.SpaceID, UserPublicID: res.UserPublicID,
		SpacePublicID: res.SpacePublicID, Name: res.Name, TemplateType: res.TemplateType,
		AssistantName: space.DefaultAssistantName,
	}, nil
}

func verifyApprovalAtomicRollback(t *testing.T, env *tier1Env, actor string, spaceID uint64) {
	t.Helper()
	ctx := context.Background()
	beforePlans := countSpacePlans(t, env.db, spaceID)
	beforeTasks := countSpaceTasks(t, env.db, spaceID)
	convID, runID := prepareWaitingApproval(t, env, actor, "回滚验证")

	failSvc := assistant.NewService(assistant.Deps{
		DB:     env.db,
		Repo:   assistant.NewMySQLRepo(env.db),
		Spaces: tier1SpaceLoader{svc: env.svcs.Space},
		Plans:  failingPlanAdapter{svc: env.svcs.Plan},
		AI:     env.aiStub,
		Cache:  env.cache,
		Clock:  env.clk,
	})
	if _, err := failSvc.ResolveApproval(ctx, actor, convID, runID, assistant.ApproveInput{
		Decision: assistant.ActionApprove, SequenceNo: 1, RequestID: cognorautil.NewPrefixedID("req"),
	}); err == nil {
		t.Fatalf("expected injected approval rollback error, got nil")
	}
	if after := countSpacePlans(t, env.db, spaceID); after != beforePlans {
		t.Fatalf("study_plans leaked after rollback: before=%d after=%d", beforePlans, after)
	}
	if afterTasks := countSpaceTasks(t, env.db, spaceID); afterTasks != beforeTasks {
		t.Fatalf("plan_tasks leaked after rollback: before=%d after=%d", beforeTasks, afterTasks)
	}
	if st := loadActionStatus(t, env.db, runID, 1); st != "PENDING" {
		t.Fatalf("pending action status after rollback = %q, want PENDING", st)
	}
	if st := loadRunStatus(t, env.db, runID); st != string(assistant.RunWaitingApproval) {
		t.Fatalf("run status after rollback = %q, want WAITING_APPROVAL", st)
	}
}

func TestTier1DecoupledRunStreamReconnectDBFallbackAndSIGTERM(t *testing.T) {
	env := openTier1Env(t, 60*time.Millisecond)
	ctx := context.Background()
	sess, _ := env.createTestActor(t, "t1sse")
	tok := sess.AccessToken
	conv, err := env.svcs.Assistant.CreateConversation(ctx, sess.User.PublicID, assistant.CreateConvInput{
		Title: "流式解耦联调",
	})
	if err != nil {
		t.Fatal(err)
	}

	httpLn, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	app := &composition.App{
		HTTPServer: httptransport.NewServer(httpLn.Addr().String(), config.HTTPConfig{}, env.svcs.API.Router()),
		Assistant:  env.svcs.Assistant,
		Logger:     cognorautil.NewLogger(nil, 0),
		TG:         cognorautil.NewTaskGroup(nil),
	}
	appCtx, cancelApp := context.WithCancel(context.Background())
	serveDone := make(chan error, 1)
	tg := cognorautil.NewTaskGroup(nil)
	tg.Go(context.Background(), "tier1-serve", func(_ context.Context) {
		serveDone <- app.ServeListeners(appCtx, httpLn, nil)
	})
	baseURL := "http://" + httpLn.Addr().String()

	// 1. Disconnect without cancel + after_seq reconnect (no duplicates/gaps) + post-60ms MySQL fallback.
	runID := verifyDisconnectAndReconnect(t, env, baseURL, tok, conv.ID)
	time.Sleep(100 * time.Millisecond)
	replayRes := doLiveSSEGet(baseURL+"/api/assistant/runs/"+runID+"/stream?after_seq=0", tok)
	if replayRes.err != nil || replayRes.status != http.StatusOK ||
		!strings.Contains(replayRes.body, "断连后完整回复") || !strings.Contains(replayRes.body, "event: done") {
		t.Fatalf("MySQL fallback replay failed: (%d, %v)\n%s", replayRes.status, replayRes.err, replayRes.body)
	}

	// 2. Real SIGTERM while live HTTP SSE is open -> prompt exit + error(5023) + MySQL INTERRUPTED.
	verifyLiveSIGTERMInterrupted(t, env, baseURL, tok, conv.ID, cancelApp, serveDone)
	tg.Wait()
}

func verifyDisconnectAndReconnect(t *testing.T, env *tier1Env, baseURL, tok, convID string) string {
	t.Helper()
	gate := make(chan struct{})
	firstSent := make(chan struct{}, 1)
	env.aiStub.setHandler(func(_ context.Context, _ ai.ExecuteTurnReq, onEv func(ai.HarnessEvent) error) error {
		_ = onEv(ai.HarnessEvent{Event: "delta", Field: "reply", Delta: "第一段"})
		time.Sleep(20 * time.Millisecond)
		select {
		case firstSent <- struct{}{}:
		default:
		}
		<-gate
		_ = onEv(ai.HarnessEvent{Event: "delta", Field: "reply", Delta: "第二段"})
		time.Sleep(20 * time.Millisecond)
		return onEv(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"断连后完整回复","model":"deepseek-flash"}`})
	})

	reqCtx, cancelReq := context.WithCancel(context.Background())
	req, err := http.NewRequestWithContext(reqCtx, http.MethodPost,
		baseURL+"/api/assistant/conversations/"+convID+"/messages/stream",
		strings.NewReader(`{"content":"测试断连续传","clientMessageId":"cm-t1-disc"}`))
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+tok)

	discDone := make(chan struct{})
	tg := cognorautil.NewTaskGroup(nil)
	tg.Go(context.Background(), "t1-disc-client", func(_ context.Context) {
		defer close(discDone)
		resp, doErr := (&http.Client{}).Do(req)
		if doErr == nil {
			_, _ = io.Copy(io.Discard, resp.Body)
			_ = resp.Body.Close()
		}
	})
	<-firstSent
	cancelReq()
	<-discDone
	tg.Wait()

	detail, err := env.svcs.Assistant.GetConversation(context.Background(), env.actorOfConv(t, convID), convID)
	if err != nil || detail.ActiveRunID == nil {
		t.Fatalf("expected active run after client disconnect, got (%+v, %v)", detail, err)
	}
	runID := *detail.ActiveRunID
	close(gate)

	sub := doLiveSSEGet(baseURL+"/api/assistant/runs/"+runID+"/stream?after_seq=1", tok)
	if sub.err != nil || sub.status != http.StatusOK ||
		!strings.Contains(sub.body, "断连后完整回复") || !strings.Contains(sub.body, "event: done") {
		t.Fatalf("after_seq reconnect failed: (%d, %v)\n%s", sub.status, sub.err, sub.body)
	}
	assertStrictlyIncreasingSeqs(t, sub.body, 1)
	return runID
}

func verifyLiveSIGTERMInterrupted(
	t *testing.T,
	env *tier1Env,
	baseURL, tok, convID string,
	cancelApp context.CancelFunc,
	serveDone <-chan error,
) {
	t.Helper()
	started := make(chan struct{}, 1)
	env.aiStub.setHandler(func(c context.Context, _ ai.ExecuteTurnReq, _ func(ai.HarnessEvent) error) error {
		select {
		case started <- struct{}{}:
		default:
		}
		<-c.Done()
		return c.Err()
	})
	sseDone := make(chan sseClientResult, 1)
	tg := cognorautil.NewTaskGroup(nil)
	tg.Go(context.Background(), "t1-sigterm-sse", func(_ context.Context) {
		sseDone <- doLiveSSEPost(
			baseURL+"/api/assistant/conversations/"+convID+"/messages/stream",
			tok,
			`{"content":"停服中断测试","clientMessageId":"cm-t1-sigterm"}`,
		)
	})
	<-started

	sdStart := time.Now()
	cancelApp()
	if err := <-serveDone; err != nil {
		t.Fatalf("ServeListeners shutdown error: %v", err)
	}
	if elapsed := time.Since(sdStart); elapsed >= 3*time.Second {
		t.Fatalf("shutdown slow/deadlocked: %v", elapsed)
	}
	sseRes := <-sseDone
	tg.Wait()
	if sseRes.err != nil || sseRes.status != http.StatusOK ||
		!strings.Contains(sseRes.body, "event: error") || !strings.Contains(sseRes.body, `"errorCode":"5023"`) {
		t.Fatalf("SIGTERM SSE body unexpected: (%d, %v)\n%s", sseRes.status, sseRes.err, sseRes.body)
	}
	var lastRunID string
	q := "SELECT last_run_id FROM assistant_conversations WHERE id = ? LIMIT 1"
	if err := env.db.SQLX().GetContext(context.Background(), &lastRunID, q, convID); err != nil {
		t.Fatalf("query last_run_id: %v", err)
	}
	if st := loadRunStatus(t, env.db, lastRunID); st != string(assistant.RunInterrupted) {
		t.Fatalf("MySQL run status after SIGTERM = %q, want INTERRUPTED", st)
	}
}

func TestTier1RedisSixScenariosAndAOFRestart(t *testing.T) {
	env := openTier1Env(t, 0)
	sess, sp := env.createTestActor(t, "t1redis")
	actor := sess.User.PublicID

	verifyRedisWSTicketAndDedup(t, env, actor, sess.AccessToken)
	verifyRedisPhotoRefAndSpaceCache(t, env, actor, sp.PublicID)
	verifyRedisRateLimitAndConvCtx(t, env, actor)
	verifyRedisAOFRestartPersistence(t, env, actor)
}

func verifyRedisWSTicketAndDedup(t *testing.T, env *tier1Env, actor, accessToken string) {
	t.Helper()
	ctx := context.Background()
	art, err := env.svcs.Recite.CreateArticle(ctx, actor, recite.CreateArticleIn{
		Title: "静夜思", Content: "床前明月光疑是地上霜",
	})
	if err != nil {
		t.Fatalf("create recite article: %v", err)
	}
	chk, err := env.svcs.Recite.StartCheck(ctx, actor, art.PublicID)
	if err != nil {
		t.Fatalf("start recite check: %v", err)
	}
	tk, err := env.svcs.Auth.IssueWSTicket(ctx, actor, auth.WSTicketInput{
		Purpose: auth.PurposeRecite, ResourceID: chk.SessionID,
	})
	if err != nil {
		t.Fatalf("issue ws ticket: %v", err)
	}
	if _, err := env.svcs.Recite.ConsumeWSTicket(ctx, tk.Ticket, chk.SessionID); err != nil {
		t.Fatalf("1st ConsumeWSTicket failed: %v", err)
	}
	if _, err := env.svcs.Recite.ConsumeWSTicket(ctx, tk.Ticket, chk.SessionID); !errors.Is(
		err, recite.ErrWSTicketInvalid,
	) {
		t.Fatalf("2nd ConsumeWSTicket = %v, want ErrWSTicketInvalid (4012)", err)
	}

	// Dedup SET NX EX 60 -> 409/4092 on duplicate; Lua release on handler error.
	r := env.svcs.API.Router()
	okKey := "idem-ok-" + cognorautil.NewPublicID()
	rec1 := doHTTPWithKey(r, http.MethodPost, "/api/assistant/conversations", accessToken, okKey, `{"title":"去重1"}`)
	rec2 := doHTTPWithKey(r, http.MethodPost, "/api/assistant/conversations", accessToken, okKey, `{"title":"去重2"}`)
	if rec1.Code != http.StatusOK || rec2.Code != http.StatusConflict ||
		!strings.Contains(rec2.Body.String(), `"code":4092`) {
		t.Fatalf("dedup conflict check failed: r1=%d r2=%d body2=%s", rec1.Code, rec2.Code, rec2.Body.String())
	}
	failKey := "idem-fail-" + cognorautil.NewPublicID()
	badBody := `{"spaceId":"nonexistent"}`
	bad := doHTTPWithKey(r, http.MethodPost, "/api/assistant/conversations", accessToken, failKey, badBody)
	retry := doHTTPWithKey(r, http.MethodPost, "/api/assistant/conversations", accessToken, failKey, `{"title":"重试"}`)
	if bad.Code < http.StatusBadRequest || retry.Code != http.StatusOK {
		t.Fatalf("dedup Lua release failed: bad=%d retry=%d body=%s", bad.Code, retry.Code, retry.Body.String())
	}
}

func verifyRedisPhotoRefAndSpaceCache(t *testing.T, env *tier1Env, actor, firstSpaceID string) {
	t.Helper()
	ctx := context.Background()
	solved, err := env.svcs.Photo.Solve(ctx, photo.SolveInput{
		ActorID: actor, ClientOCRText: "求 2+2",
	})
	if err != nil {
		t.Fatalf("photo Solve: %v", err)
	}
	if _, err := env.cache.GetPhotoRef(ctx, solved.JudgeSessionID); err != nil {
		t.Fatalf("photo_ref missing in real redis after Solve: %v", err)
	}
	if _, err := env.svcs.Photo.Judge(ctx, photo.JudgeInput{
		ActorID: actor, JudgeSessionID: solved.JudgeSessionID, ClientOCRText: "4",
	}); err != nil {
		t.Fatalf("photo Judge: %v", err)
	}
	if _, err := env.cache.GetPhotoRef(ctx, solved.JudgeSessionID); !errors.Is(err, apperr.ErrPhotoRefExpired) {
		t.Fatalf("photo_ref should be deleted after Judge, got %v", err)
	}
	// Expired / deleted Redis ref returns 4094 on Judge.
	solved2, err := env.svcs.Photo.Solve(ctx, photo.SolveInput{ActorID: actor, ClientOCRText: "求 3+3"})
	if err != nil {
		t.Fatalf("photo Solve2: %v", err)
	}
	_ = env.cache.DelPhotoRef(ctx, solved2.JudgeSessionID)
	if _, err := env.svcs.Photo.Judge(ctx, photo.JudgeInput{
		ActorID: actor, JudgeSessionID: solved2.JudgeSessionID, ClientOCRText: "6",
	}); !errors.Is(err, apperr.ErrPhotoRefExpired) {
		t.Fatalf("expired photo Judge = %v, want 4094 ErrPhotoRefExpired", err)
	}

	// Space user_space hot cache invalidated by UpdatePersona & Activate.
	if _, err := env.svcs.Space.GetCurrentCached(ctx, actor); err != nil {
		t.Fatalf("GetCurrentCached: %v", err)
	}
	if _, hit, err := env.cache.GetUserSpace(ctx, actor); err != nil || !hit {
		t.Fatalf("expected user_space cache hit, got hit=%v err=%v", hit, err)
	}
	if _, err := env.svcs.Space.UpdatePersona(ctx, actor, firstSpaceID, space.PersonaInput{
		AssistantName: "新助教名", Bio: "严格教练",
	}); err != nil {
		t.Fatalf("UpdatePersona: %v", err)
	}
	if _, hit, _ := env.cache.GetUserSpace(ctx, actor); hit {
		t.Fatalf("user_space cache was not invalidated by UpdatePersona")
	}
	cached, err := env.svcs.Space.GetCurrentCached(ctx, actor)
	if err != nil || cached.AssistantName != "新助教名" {
		t.Fatalf("reloaded persona = (%+v, %v), want 新助教名", cached, err)
	}
	sp2, err := env.svcs.Space.CreateAndActivate(ctx, actor, space.CreateInput{Name: "英语空间", TemplateType: "语言"})
	if err != nil {
		t.Fatalf("CreateAndActivate: %v", err)
	}
	if _, hit, _ := env.cache.GetUserSpace(ctx, actor); hit {
		t.Fatalf("user_space cache was not invalidated by space switch")
	}
	reloaded, err := env.svcs.Space.GetCurrentCached(ctx, actor)
	if err != nil || reloaded.SpacePublicID != sp2.PublicID {
		t.Fatalf("reloaded space = (%+v, %v), want %s", reloaded, err, sp2.PublicID)
	}
	if _, err := env.svcs.Space.Activate(ctx, actor, firstSpaceID); err != nil {
		t.Fatalf("Activate space switch: %v", err)
	}
	if _, hit, _ := env.cache.GetUserSpace(ctx, actor); hit {
		t.Fatalf("user_space cache was not invalidated by Activate")
	}
	switched, err := env.svcs.Space.GetCurrentCached(ctx, actor)
	if err != nil || switched.SpacePublicID != firstSpaceID {
		t.Fatalf("switched space = (%+v, %v), want %s", switched, err, firstSpaceID)
	}
}

func verifyRedisRateLimitAndConvCtx(t *testing.T, env *tier1Env, actor string) {
	t.Helper()
	ctx := context.Background()
	win := "t1_" + cognorautil.NewPublicID()
	for i := 1; i <= 2; i++ {
		ok, cnt, err := env.cache.AllowRate(ctx, redis.BucketOCR, actor, win, 2, 10*time.Second)
		if err != nil || !ok || cnt != int64(i) {
			t.Fatalf("AllowRate #%d = (%v, %d, %v)", i, ok, cnt, err)
		}
	}
	ok, cnt, err := env.cache.AllowRate(ctx, redis.BucketOCR, actor, win, 2, 10*time.Second)
	if err != nil || ok || cnt != 3 {
		t.Fatalf("AllowRate #3 = (%v, %d, %v), want false/3", ok, cnt, err)
	}

	conv, err := env.svcs.Assistant.CreateConversation(ctx, actor, assistant.CreateConvInput{Title: "上下文缓存"})
	if err != nil {
		t.Fatal(err)
	}
	env.aiStub.setHandler(func(_ context.Context, _ ai.ExecuteTurnReq, onEv func(ai.HarnessEvent) error) error {
		return onEv(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"首轮完成"}`})
	})
	h, err := env.svcs.Assistant.SendMessage(ctx, actor, conv.ID, assistant.SendMsgInput{
		Content: "第一轮", ClientMessageID: cognorautil.NewPublicID(),
	})
	if err != nil {
		t.Fatal(err)
	}
	_ = h.Stream(ctx, func(_ assistant.StreamEvent) error { return nil })
	if err := env.cache.SetConvCtx(ctx, conv.ID, redis.ConvCtx{Summary: "AOF摘要"}); err != nil {
		t.Fatalf("SetConvCtx: %v", err)
	}
	got, hit, err := env.cache.GetConvCtx(ctx, conv.ID)
	if err != nil || !hit || got.Summary != "AOF摘要" {
		t.Fatalf("GetConvCtx = (%+v, %v, %v)", got, hit, err)
	}
}

func verifyRedisAOFRestartPersistence(t *testing.T, env *tier1Env, actor string) {
	t.Helper()
	if env.redisContainer == "" {
		t.Log("TIER1_REDIS_CONTAINER unset; skipping docker restart AOF check")
		return
	}
	ctx := context.Background()
	sessID := cognorautil.NewPublicID()
	convID := "conv-aof-" + cognorautil.NewPublicID()
	if err := env.cache.SetPhotoRef(ctx, sessID, redis.PhotoRef{
		JudgeSessionID: sessID, QuestionText: "AOF持久化题干", ReferenceAnswer: "42",
	}); err != nil {
		t.Fatalf("SetPhotoRef before restart: %v", err)
	}
	if err := env.cache.SetConvCtx(ctx, convID, redis.ConvCtx{Summary: "AOF重启留存-" + actor}); err != nil {
		t.Fatalf("SetConvCtx before restart: %v", err)
	}
	// Wait > 1s for appendfsync everysec to flush AOF file on disk.
	time.Sleep(1500 * time.Millisecond)

	cmd := exec.CommandContext(ctx, "docker", "restart", env.redisContainer)
	if out, err := cmd.CombinedOutput(); err != nil {
		t.Fatalf("docker restart %s failed: %v\n%s", env.redisContainer, err, string(out))
	}
	deadline := time.Now().Add(15 * time.Second)
	for time.Now().Before(deadline) {
		if err := env.cache.Ping(ctx); err == nil {
			break
		}
		time.Sleep(200 * time.Millisecond)
	}
	if err := env.cache.Ping(ctx); err != nil {
		t.Fatalf("redis did not recover after restart: %v", err)
	}
	ref, err := env.cache.GetPhotoRef(ctx, sessID)
	if err != nil || ref.ReferenceAnswer != "42" {
		t.Fatalf("AOF photo_ref lost after restart: (%+v, %v)", ref, err)
	}
	cctx, hit, err := env.cache.GetConvCtx(ctx, convID)
	if err != nil || !hit || cctx.Summary != "AOF重启留存-"+actor {
		t.Fatalf("AOF conv_ctx lost after restart: (%+v, %v, %v)", cctx, hit, err)
	}
}

func (e *tier1Env) actorOfConv(t *testing.T, convID string) string {
	t.Helper()
	var pubID string
	q := `SELECT u.public_id FROM assistant_conversations c
		JOIN users u ON u.id = c.user_id WHERE c.id = ? LIMIT 1`
	if err := e.db.SQLX().GetContext(context.Background(), &pubID, q, convID); err != nil {
		t.Fatalf("lookup conv owner: %v", err)
	}
	return pubID
}

func countSpacePlans(t *testing.T, db *database.DB, spaceID uint64) int {
	t.Helper()
	var cnt int
	q := "SELECT COUNT(*) FROM study_plans WHERE space_id = ? AND is_deleted = 0"
	if err := db.SQLX().GetContext(context.Background(), &cnt, q, spaceID); err != nil {
		t.Fatalf("count study_plans: %v", err)
	}
	return cnt
}

func countSpaceTasks(t *testing.T, db *database.DB, spaceID uint64) int {
	t.Helper()
	var cnt int
	q := "SELECT COUNT(*) FROM plan_tasks WHERE space_id = ? AND is_deleted = 0"
	if err := db.SQLX().GetContext(context.Background(), &cnt, q, spaceID); err != nil {
		t.Fatalf("count plan_tasks: %v", err)
	}
	return cnt
}

func loadActionStatus(t *testing.T, db *database.DB, runID string, seq uint32) string {
	t.Helper()
	var status string
	q := "SELECT status FROM assistant_pending_actions WHERE run_id = ? AND sequence_no = ? LIMIT 1"
	if err := db.SQLX().GetContext(context.Background(), &status, q, runID, seq); err != nil {
		t.Fatalf("load action status: %v", err)
	}
	return status
}

func loadRunStatus(t *testing.T, db *database.DB, runID string) string {
	t.Helper()
	var status string
	q := "SELECT status FROM assistant_runs WHERE id = ? LIMIT 1"
	if err := db.SQLX().GetContext(context.Background(), &status, q, runID); err != nil {
		t.Fatalf("load run status: %v", err)
	}
	return status
}

func doLiveSSEGet(url, bearer string) sseClientResult {
	req, err := http.NewRequestWithContext(context.Background(), http.MethodGet, url, nil)
	if err != nil {
		return sseClientResult{err: err}
	}
	req.Header.Set("Authorization", "Bearer "+bearer)
	resp, err := (&http.Client{Timeout: 5 * time.Second}).Do(req)
	if err != nil {
		return sseClientResult{err: err}
	}
	defer func() { _ = resp.Body.Close() }()
	raw, readErr := io.ReadAll(resp.Body)
	return sseClientResult{status: resp.StatusCode, body: string(raw), err: readErr}
}

func doHTTPWithKey(h http.Handler, method, path, token, idemKey, body string) *httptest.ResponseRecorder {
	req := httptest.NewRequest(method, path, bytes.NewBufferString(body))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Idempotency-Key", idemKey)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func assertStrictlyIncreasingSeqs(t *testing.T, sseBody string, afterSeq int64) {
	t.Helper()
	prev := afterSeq
	seen := 0
	for _, line := range strings.Split(sseBody, "\n") {
		if !strings.HasPrefix(line, "id: ") {
			continue
		}
		seq, err := strconv.ParseInt(strings.TrimSpace(strings.TrimPrefix(line, "id: ")), 10, 64)
		if err != nil {
			t.Fatalf("parse sse id %q: %v", line, err)
		}
		if seq <= prev {
			t.Fatalf("non-increasing or duplicate SSE seq: got %d after %d\n%s", seq, prev, sseBody)
		}
		if seen == 0 && seq != afterSeq+1 {
			t.Fatalf("SSE seq gap after reconnect: got first seq %d, want %d\n%s", seq, afterSeq+1, sseBody)
		}
		if seen > 0 && seq != prev+1 {
			t.Fatalf("SSE seq gap: got %d after %d\n%s", seq, prev, sseBody)
		}
		prev = seq
		seen++
	}
	if seen == 0 {
		t.Fatalf("no SSE id frames found:\n%s", sseBody)
	}
	// Ensure JSON payloads decode cleanly.
	for _, line := range strings.Split(sseBody, "\n") {
		if strings.HasPrefix(line, "data: ") {
			var obj map[string]any
			if err := json.Unmarshal([]byte(strings.TrimPrefix(line, "data: ")), &obj); err != nil {
				t.Fatalf("invalid SSE JSON %q: %v", line, err)
			}
		}
	}
}
