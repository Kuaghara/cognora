package photo_test

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/photo"
	"github.com/Kuaghara/cognora/business-api/internal/photo/photofake"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
)

type photoTestEnv struct {
	svc  *photo.Service
	repo *photofake.Repo
	refs *redisfake.Fake
	ai   *aifake.Fake
	clk  *cognorautil.FixedClock
}

func newTestPhotoEnv(t *testing.T) *photoTestEnv {
	t.Helper()
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	repo := photofake.New()
	repo.SetActiveSpace("user-1", "space-1")
	refs := redisfake.New(clk)
	aiSvc := aifake.New()
	solveJSON := `{"questionText":"求 2x+3=7 的解","answer":"x=2",` +
		`"analysis":"移项得 2x=4，故 x=2","knowledgeTags":["一元一次方程","代数"],"resultSource":"SERVER_AI"}`
	judgeJSON := `{"isCorrect":true,"score":98,"errorType":"NONE",` +
		`"explanation":"解答步骤完整且结果正确","analysis":"与参考解一致",` +
		`"knowledgeTags":["一元一次方程"],"resultSource":"SERVER_AI"}`
	aiSvc.SolveEvents = []ai.FeatureEvent{
		{Event: "meta", Stage: "received"},
		{Event: "progress", Stage: "ocr"},
		{Event: "delta", Field: "analysis", Delta: "解题步骤..."},
		{Event: "final", ResultJSON: solveJSON},
		{Event: "done"},
	}
	aiSvc.JudgeEvents = []ai.FeatureEvent{
		{Event: "progress", Stage: "judge"},
		{Event: "final", ResultJSON: judgeJSON},
		{Event: "done"},
	}
	svc, err := photo.NewService(photo.Deps{
		Repo:   repo,
		Spaces: repo,
		Refs:   refs,
		AI:     aiSvc,
		Clock:  clk,
	})
	if err != nil {
		t.Fatalf("NewService() err = %v", err)
	}
	return &photoTestEnv{svc: svc, repo: repo, refs: refs, ai: aiSvc, clk: clk}
}

func TestPhotoSolveAndJudgeLifecycle(t *testing.T) {
	ctx := context.Background()
	env := newTestPhotoEnv(t)

	var streamed []photo.StreamEvent
	solveRes, err := env.svc.SolveStream(ctx, photo.SolveInput{
		ActorID:  "user-1",
		Image:    []byte("fake-jpeg-bytes"),
		MimeType: "image/jpeg",
	}, func(ev photo.StreamEvent) error {
		streamed = append(streamed, ev)
		return nil
	})
	if err != nil {
		t.Fatalf("SolveStream() err = %v", err)
	}
	if solveRes.Mode != photo.ModeSolve || solveRes.Solution.Answer != "x=2" {
		t.Fatalf("unexpected solve result: %+v", solveRes)
	}
	if len(streamed) != 3 {
		t.Fatalf("streamed events = %d, want 3", len(streamed))
	}

	// 验证 MySQL problem_records 不存参考答案，且状态为 SOLVE。
	rec, err := env.svc.GetRecord(ctx, "user-1", solveRes.ProblemRecordID)
	if err != nil {
		t.Fatalf("GetRecord() err = %v", err)
	}
	if rec.Mode != photo.ModeSolve || rec.AnswerText != "" || rec.IsCorrect != nil || rec.Score != nil {
		t.Fatalf("SOLVE record must not persist answer or judge fields: %+v", rec)
	}

	// 验证 Redis 中存在 30m 参考解。
	ref, err := env.refs.GetPhotoRef(ctx, solveRes.JudgeSessionID)
	if err != nil {
		t.Fatalf("GetPhotoRef() err = %v", err)
	}
	if ref.ReferenceAnswer != "x=2" || ref.QuestionText != "求 2x+3=7 的解" {
		t.Fatalf("unexpected redis photo ref: %+v", ref)
	}

	// 执行第二步判题：验证参考解通过 gRPC 传给 ai-service，且完成后立即删除 Redis 键。
	judgeRes, err := env.svc.JudgeStream(ctx, photo.JudgeInput{
		ActorID:        "user-1",
		JudgeSessionID: solveRes.JudgeSessionID,
		Image:          []byte("handwritten-ans"),
		MimeType:       "image/png",
	}, nil)
	if err != nil {
		t.Fatalf("JudgeStream() err = %v", err)
	}
	if judgeRes.Mode != photo.ModeJudge || !judgeRes.IsCorrect || judgeRes.Score != 98 {
		t.Fatalf("unexpected judge result: %+v", judgeRes)
	}
	if env.ai.LastJudgeReq == nil ||
		env.ai.LastJudgeReq.QuestionText != "求 2x+3=7 的解" ||
		env.ai.LastJudgeReq.ReferenceAnswer != "x=2" ||
		env.ai.LastJudgeReq.ReferenceAnalysis != "移项得 2x=4，故 x=2" {
		t.Fatalf("PhotoJudge must receive Redis reference fields, got: %+v", env.ai.LastJudgeReq)
	}

	// 验证完成后 Redis 键已被立即删除，且会话状态为 COMPLETED。
	if _, err := env.refs.GetPhotoRef(ctx, solveRes.JudgeSessionID); !errors.Is(err, apperr.ErrPhotoRefExpired) {
		t.Fatalf("expected Redis photo_ref deleted after judge, got err = %v", err)
	}
	if got := env.repo.SessionStatus(solveRes.JudgeSessionID); got != photo.StatusCompleted {
		t.Fatalf("session status = %s, want COMPLETED", got)
	}

	// 验证同一会话二次判题返回 4094。
	_, err = env.svc.Judge(ctx, photo.JudgeInput{
		ActorID:        "user-1",
		JudgeSessionID: solveRes.JudgeSessionID,
		ClientOCRText:  "x=2",
	})
	if !errors.Is(err, photo.ErrPhotoRefExpired) {
		t.Fatalf("second judge err = %v, want ErrPhotoRefExpired (4094)", err)
	}
}

func TestPhotoJudgeExpiryAndIsolation(t *testing.T) {
	ctx := context.Background()

	cases := []struct {
		name    string
		prepare func(env *photoTestEnv, sessID string)
		actor   string
		wantErr error
	}{
		{
			name: "Redis 参考解过期返回 4094",
			prepare: func(env *photoTestEnv, sessID string) {
				_ = env.refs.DelPhotoRef(ctx, sessID)
			},
			actor:   "user-1",
			wantErr: photo.ErrPhotoRefExpired,
		},
		{
			name: "超过 30m 判题窗口返回 4094",
			prepare: func(env *photoTestEnv, _ string) {
				env.clk.Advance(31 * time.Minute)
			},
			actor:   "user-1",
			wantErr: photo.ErrPhotoRefExpired,
		},
		{
			name: "并发判题返回 4093",
			prepare: func(env *photoTestEnv, sessID string) {
				env.repo.ForceSessionStatus(sessID, photo.StatusJudging)
			},
			actor:   "user-1",
			wantErr: photo.ErrSessionConflict,
		},
		{
			name: "跨用户判题隔离返回 4040",
			prepare: func(env *photoTestEnv, _ string) {
				env.repo.SetActiveSpace("user-2", "space-2")
			},
			actor:   "user-2",
			wantErr: photo.ErrNotFound,
		},
		{
			name: "跨空间切换隔离返回 4040",
			prepare: func(env *photoTestEnv, _ string) {
				env.repo.SetActiveSpace("user-1", "space-other")
			},
			actor:   "user-1",
			wantErr: photo.ErrNotFound,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			env := newTestPhotoEnv(t)
			solved, err := env.svc.Solve(ctx, photo.SolveInput{
				ActorID:       "user-1",
				ClientOCRText: "2+2",
			})
			if err != nil {
				t.Fatalf("Solve() err = %v", err)
			}
			tc.prepare(env, solved.JudgeSessionID)
			_, err = env.svc.Judge(ctx, photo.JudgeInput{
				ActorID:        tc.actor,
				JudgeSessionID: solved.JudgeSessionID,
				ClientOCRText:  "4",
			})
			if !errors.Is(err, tc.wantErr) {
				t.Fatalf("Judge() err = %v, want %v", err, tc.wantErr)
			}
		})
	}
}

func TestPhotoValidationAndRuleFallback(t *testing.T) {
	ctx := context.Background()

	t.Run("图片超过 5MB 返回 4000", func(t *testing.T) {
		env := newTestPhotoEnv(t)
		oversized := make([]byte, photo.MaxImageBytes+1)
		_, err := env.svc.Solve(ctx, photo.SolveInput{
			ActorID:  "user-1",
			Image:    oversized,
			MimeType: "image/jpeg",
		})
		if !errors.Is(err, photo.ErrImageTooLarge) {
			t.Fatalf("err = %v, want ErrImageTooLarge", err)
		}
	})

	t.Run("无激活空间返回 4091", func(t *testing.T) {
		env := newTestPhotoEnv(t)
		_, err := env.svc.Solve(ctx, photo.SolveInput{
			ActorID:       "user-no-space",
			ClientOCRText: "1+1",
		})
		if !errors.Is(err, photo.ErrNoActiveSpace) {
			t.Fatalf("err = %v, want ErrNoActiveSpace", err)
		}
	})

	t.Run("AI 不可用时基础算式降级规则引擎", func(t *testing.T) {
		env := newTestPhotoEnv(t)
		env.ai.SolveEvents = []ai.FeatureEvent{
			{Event: "error", ErrorCode: "UNAVAILABLE", ErrorMessage: "down"},
		}
		env.ai.JudgeEvents = []ai.FeatureEvent{
			{Event: "error", ErrorCode: "UNAVAILABLE", ErrorMessage: "down"},
		}
		res, err := env.svc.Solve(ctx, photo.SolveInput{
			ActorID:       "user-1",
			ClientOCRText: "计算 12 × 3 = ?",
		})
		if err != nil {
			t.Fatalf("rule fallback Solve() err = %v", err)
		}
		if res.ResultSource != photo.SourceRule || res.Solution.Answer != "36" {
			t.Fatalf("unexpected fallback solve: %+v", res)
		}
		jRes, err := env.svc.Judge(ctx, photo.JudgeInput{
			ActorID:        "user-1",
			JudgeSessionID: res.JudgeSessionID,
			ClientOCRText:  "答案是 35",
		})
		if err != nil {
			t.Fatalf("rule fallback Judge() err = %v", err)
		}
		if jRes.ResultSource != photo.SourceRule || jRes.IsCorrect || jRes.Score != 0 {
			t.Fatalf("unexpected fallback judge: %+v", jRes)
		}
	})

	t.Run("判题 AI 瞬时失败时回退会话为 SOLVED 供重试", func(t *testing.T) {
		env := newTestPhotoEnv(t)
		solved, err := env.svc.Solve(ctx, photo.SolveInput{
			ActorID:       "user-1",
			ClientOCRText: "证明拉格朗日中值定理",
		})
		if err != nil {
			t.Fatalf("Solve() err = %v", err)
		}
		env.ai.JudgeEvents = []ai.FeatureEvent{
			{Event: "error", ErrorCode: "DEADLINE_EXCEEDED", ErrorMessage: "timeout"},
		}
		_, err = env.svc.Judge(ctx, photo.JudgeInput{
			ActorID:        "user-1",
			JudgeSessionID: solved.JudgeSessionID,
			Image:          []byte("img"),
			MimeType:       "image/jpeg",
		})
		if err == nil {
			t.Fatal("expected timeout error")
		}
		if got := env.repo.SessionStatus(solved.JudgeSessionID); got != photo.StatusSolved {
			t.Fatalf("status = %s, want SOLVED for retry", got)
		}
	})
}

func TestPhotoListAndGetIsolation(t *testing.T) {
	ctx := context.Background()
	env := newTestPhotoEnv(t)

	r1, err := env.svc.Solve(ctx, photo.SolveInput{ActorID: "user-1", ClientOCRText: "1+1"})
	if err != nil {
		t.Fatal(err)
	}
	env.clk.Advance(time.Minute)
	r2, err := env.svc.Solve(ctx, photo.SolveInput{ActorID: "user-1", ClientOCRText: "2+2"})
	if err != nil {
		t.Fatal(err)
	}

	page, err := env.svc.ListRecords(ctx, "user-1", photo.ListFilter{Page: 1, Size: 1})
	if err != nil {
		t.Fatal(err)
	}
	if page.Total != 2 || !page.HasNext || len(page.Items) != 1 || page.Items[0].PublicID != r2.ProblemRecordID {
		t.Fatalf("unexpected page: %+v", page)
	}

	// 跨用户访问返回 4040。
	env.repo.SetActiveSpace("user-2", "space-2")
	if _, err := env.svc.GetRecord(ctx, "user-2", r1.ProblemRecordID); !errors.Is(err, photo.ErrNotFound) {
		t.Fatalf("cross-user GetRecord err = %v, want ErrNotFound", err)
	}
}

func TestPhotoStreamCancelledSkipsRuleFallback(t *testing.T) {
	ctx := context.Background()
	cases := []struct {
		name   string
		events []ai.FeatureEvent
	}{
		{
			name:   "cancelled 终态事件返回 context.Canceled 且不降级规则",
			events: []ai.FeatureEvent{{Event: "cancelled"}},
		},
		{
			name:   "CANCELLED 错误码返回 context.Canceled 且不降级规则",
			events: []ai.FeatureEvent{{Event: "error", ErrorCode: "CANCELLED", ErrorMessage: "aborted"}},
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			env := newTestPhotoEnv(t)
			env.ai.SolveEvents = tc.events
			_, err := env.svc.Solve(ctx, photo.SolveInput{
				ActorID:       "user-1",
				ClientOCRText: "1 + 1",
			})
			if !errors.Is(err, context.Canceled) {
				t.Fatalf("Solve() err = %v, want context.Canceled", err)
			}
		})
	}
}
