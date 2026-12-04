package recommendation_test

import (
	"context"
	"errors"
	"fmt"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation"
	"github.com/Kuaghara/cognora/business-api/internal/recommendation/recommendationfake"
)

func newTestService(
	t *testing.T,
	clk cognorautil.Clock,
	aiClient recommendation.AIGenerator,
) (*recommendation.Service, *recommendationfake.Store) {
	t.Helper()
	store := recommendationfake.New(clk)
	svc, err := recommendation.NewService(recommendation.Deps{
		Repo:   store,
		Spaces: store,
		AI:     aiClient,
		Clock:  clk,
	})
	if err != nil {
		t.Fatalf("NewService failed: %v", err)
	}
	return svc, store
}

func TestGenerateValidation(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 8, 0, 0, 0, time.UTC)}
	svc, store := newTestService(t, clk, aifake.New())
	store.SetActiveSpace("user-1", "space-1")

	cases := []struct {
		name    string
		userID  string
		input   recommendation.GenerateInput
		wantErr error
	}{
		{
			name:    "empty actor",
			userID:  " ",
			input:   recommendation.GenerateInput{KnowledgeTags: []string{"微积分"}, Count: 1},
			wantErr: recommendation.ErrInvalidActor,
		},
		{
			name:    "no active space",
			userID:  "user-no-space",
			input:   recommendation.GenerateInput{KnowledgeTags: []string{"微积分"}, Count: 1},
			wantErr: apperr.ErrNoActiveSpace,
		},
		{
			name:    "empty tags",
			userID:  "user-1",
			input:   recommendation.GenerateInput{KnowledgeTags: nil, Count: 1},
			wantErr: recommendation.ErrInvalidInput,
		},
		{
			name:    "blank tag",
			userID:  "user-1",
			input:   recommendation.GenerateInput{KnowledgeTags: []string{"   "}, Count: 1},
			wantErr: recommendation.ErrInvalidInput,
		},
		{
			name:    "count zero",
			userID:  "user-1",
			input:   recommendation.GenerateInput{KnowledgeTags: []string{"微积分"}, Count: 0},
			wantErr: recommendation.ErrInvalidInput,
		},
		{
			name:    "count exceeds max 5",
			userID:  "user-1",
			input:   recommendation.GenerateInput{KnowledgeTags: []string{"微积分"}, Count: 6},
			wantErr: recommendation.ErrInvalidInput,
		},
		{
			name:   "invalid source",
			userID: "user-1",
			input: recommendation.GenerateInput{
				KnowledgeTags: []string{"微积分"},
				Count:         2,
				Source:        "UNKNOWN",
			},
			wantErr: recommendation.ErrInvalidInput,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			_, err := svc.Generate(context.Background(), tc.userID, tc.input)
			if !errors.Is(err, tc.wantErr) {
				t.Fatalf("Generate err = %v, want %v", err, tc.wantErr)
			}
		})
	}
}

func TestGenerateAISuccess(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 8, 0, 0, 0, time.UTC)}
	fakeAI := aifake.New()
	fakeAI.RecResp = ai.RecommendResp{
		Items: []ai.RecommendItem{
			{
				Question:      "求极限 lim(x->0) sin(x)/x",
				AnswerText:    "利用重要极限结论等于 1",
				KnowledgeTags: []string{"极限", " 极限 ", "微积分"},
				Reason:        "高频基础题",
				Priority:      5,
			},
			{
				Question:      "计算不定积分 ∫x e^x dx",
				AnswerText:    "分部积分得 (x-1)e^x + C",
				KnowledgeTags: []string{"积分"},
				Reason:        "强化分部积分",
				Priority:      0, // defaults to 3
			},
			{
				Question:      "超出数量的第 3 题",
				AnswerText:    "不应返回",
				KnowledgeTags: []string{"微积分"},
				Reason:        "截断验证",
				Priority:      2,
			},
		},
	}
	svc, store := newTestService(t, clk, fakeAI)
	store.SetActiveSpace("user-1", "space-1")

	res, err := svc.Generate(context.Background(), "user-1", recommendation.GenerateInput{
		KnowledgeTags: []string{"极限", "积分"},
		Count:         2,
		Source:        recommendation.SourceAI,
	})
	if err != nil {
		t.Fatalf("Generate failed: %v", err)
	}
	if res.Source != recommendation.SourceAI || res.GroupID == "" {
		t.Fatalf("unexpected result header: %+v", res)
	}
	if len(res.Items) != 2 {
		t.Fatalf("len(items) = %d, want 2", len(res.Items))
	}
	if res.Items[0].PublicID == "" || res.Items[0].PublicID == res.Items[1].PublicID {
		t.Fatalf("expected unique non-empty public IDs: %+v", res.Items)
	}
	if len(res.Items[0].KnowledgeTags) != 2 || res.Items[0].KnowledgeTag != "极限" {
		t.Fatalf("tags not normalized: %+v", res.Items[0].KnowledgeTags)
	}
	if res.Items[1].Priority != recommendation.DefaultPriority {
		t.Fatalf("default priority = %d, want %d", res.Items[1].Priority, recommendation.DefaultPriority)
	}
}

func TestGenerateAIFallbackAndErrors(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 8, 0, 0, 0, time.UTC)}

	t.Run("ai unavailable falls back to rule templates", func(t *testing.T) {
		fakeAI := aifake.New()
		fakeAI.RecErr = apperr.UpstreamDown("ai down", errors.New("dial err"))
		svc, store := newTestService(t, clk, fakeAI)
		store.SetActiveSpace("user-1", "space-1")

		res, err := svc.Generate(context.Background(), "user-1", recommendation.GenerateInput{
			KnowledgeTags: []string{"线性代数", "特征值"},
			Count:         3,
		})
		if err != nil {
			t.Fatalf("expected rule fallback, got err: %v", err)
		}
		if res.Source != recommendation.SourceRule || len(res.Items) != 3 {
			t.Fatalf("unexpected fallback result: %+v", res)
		}
		for _, it := range res.Items {
			if it.Source != recommendation.SourceRule || it.Question == "" || it.AnswerText == "" {
				t.Fatalf("invalid rule item: %+v", it)
			}
		}
	})

	t.Run("canceled context does not silently fallback", func(t *testing.T) {
		fakeAI := aifake.New()
		fakeAI.RecErr = context.Canceled
		svc, store := newTestService(t, clk, fakeAI)
		store.SetActiveSpace("user-1", "space-1")

		ctx, cancel := context.WithCancel(context.Background())
		cancel()
		_, err := svc.Generate(ctx, "user-1", recommendation.GenerateInput{
			KnowledgeTags: []string{"线性代数"},
			Count:         1,
		})
		if !errors.Is(err, context.Canceled) {
			t.Fatalf("err = %v, want context.Canceled", err)
		}
	})

	t.Run("malformed AI schema returns 4220", func(t *testing.T) {
		fakeAI := aifake.New()
		fakeAI.RecResp = ai.RecommendResp{
			Items: []ai.RecommendItem{
				{Question: "", AnswerText: "a", Reason: "r", Priority: 3},
			},
		}
		svc, store := newTestService(t, clk, fakeAI)
		store.SetActiveSpace("user-1", "space-1")

		_, err := svc.Generate(context.Background(), "user-1", recommendation.GenerateInput{
			KnowledgeTags: []string{"极限"},
			Count:         1,
		})
		if !errors.Is(err, recommendation.ErrSchemaInvalid) {
			t.Fatalf("err = %v, want ErrSchemaInvalid", err)
		}
	})
}

func TestGenerateEnforcesFiftyCapAndDedup(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 8, 0, 0, 0, time.UTC)}
	fakeAI := aifake.New()
	svc, store := newTestService(t, clk, fakeAI)
	store.SetActiveSpace("user-1", "space-1")

	// 插入 50 条优先级为 1..2 的旧推荐题。
	for batch := 0; batch < 10; batch++ {
		clk.Advance(time.Minute)
		fakeAI.RecResp = ai.RecommendResp{Items: make([]ai.RecommendItem, 0, 5)}
		for i := 0; i < 5; i++ {
			prio := int32(2)
			if batch == 0 && i < 3 {
				prio = 1 // 最低优先级，应最先被淘汰
			}
			fakeAI.RecResp.Items = append(fakeAI.RecResp.Items, ai.RecommendItem{
				Question:      fmt.Sprintf("旧题-%d-%d", batch, i),
				AnswerText:    "答案",
				KnowledgeTags: []string{"高数"},
				Reason:        "旧原因",
				Priority:      prio,
			})
		}
		if _, err := svc.Generate(context.Background(), "user-1", recommendation.GenerateInput{
			KnowledgeTags: []string{"高数"},
			Count:         5,
		}); err != nil {
			t.Fatalf("seed batch %d failed: %v", batch, err)
		}
	}

	// 再生成 3 条高优先级（5）新题 + 1 条重复题。
	clk.Advance(time.Minute)
	fakeAI.RecResp = ai.RecommendResp{
		Items: []ai.RecommendItem{
			{Question: "旧题-9-0", AnswerText: "重复", KnowledgeTags: []string{"高数"}, Reason: "重复", Priority: 5},
			{Question: "新题-高优-1", AnswerText: "答1", KnowledgeTags: []string{"高数"}, Reason: "重点", Priority: 5},
			{Question: "新题-高优-2", AnswerText: "答2", KnowledgeTags: []string{"高数"}, Reason: "重点", Priority: 5},
			{Question: "新题-高优-3", AnswerText: "答3", KnowledgeTags: []string{"高数"}, Reason: "重点", Priority: 5},
		},
	}
	res, err := svc.Generate(context.Background(), "user-1", recommendation.GenerateInput{
		KnowledgeTags: []string{"高数"},
		Count:         4,
	})
	if err != nil {
		t.Fatalf("overflow generate failed: %v", err)
	}
	if res.DeduplicatedCount != 1 || len(res.Items) != 3 {
		t.Fatalf("dedup=%d len=%d, want dedup=1 len=3", res.DeduplicatedCount, len(res.Items))
	}

	listed, err := svc.List(context.Background(), "user-1")
	if err != nil {
		t.Fatalf("List failed: %v", err)
	}
	if len(listed) != recommendation.KeepPerSpace {
		t.Fatalf("len(listed) = %d, want %d", len(listed), recommendation.KeepPerSpace)
	}
	// 前 3 条应为最高优先级的新题，且所有 priority=1 的旧题都已被淘汰。
	for i := 0; i < 3; i++ {
		if listed[i].Priority != 5 {
			t.Fatalf("listed[%d].Priority = %d, want 5", i, listed[i].Priority)
		}
	}
	for _, it := range listed {
		if it.Priority == 1 {
			t.Fatalf("expected priority=1 item %q to be evicted", it.Question)
		}
	}
}

func TestCrossUserAndCrossSpaceIsolation(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 8, 0, 0, 0, time.UTC)}
	svc, store := newTestService(t, clk, nil)
	store.SetActiveSpace("user-1", "space-1")
	store.AddOwnedSpace("user-1", "space-2")
	store.SetActiveSpace("user-2", "space-other")

	res, err := svc.GenerateForSpace(context.Background(), "user-1", "space-1", recommendation.GenerateInput{
		KnowledgeTags: []string{"英语"},
		Count:         2,
		Source:        recommendation.SourceRule,
	})
	if err != nil {
		t.Fatalf("GenerateForSpace failed: %v", err)
	}
	targetID := res.Items[0].PublicID

	// 跨用户尝试向他人空间生成必须失败。
	if _, err := svc.GenerateForSpace(context.Background(), "user-2", "space-1", recommendation.GenerateInput{
		KnowledgeTags: []string{"英语"},
		Count:         1,
		Source:        recommendation.SourceRule,
	}); !errors.Is(err, recommendation.ErrNotFound) {
		t.Fatalf("cross-user GenerateForSpace err = %v, want ErrNotFound", err)
	}

	// 跨用户列表不可见 user-1 的推荐题。
	user2List, err := svc.List(context.Background(), "user-2")
	if err != nil {
		t.Fatalf("user-2 List failed: %v", err)
	}
	if len(user2List) != 0 {
		t.Fatalf("user-2 saw %d items from user-1", len(user2List))
	}

	// 跨用户删除返回 404。
	if err := svc.Delete(context.Background(), "user-2", targetID); !errors.Is(err, recommendation.ErrNotFound) {
		t.Fatalf("cross-user Delete err = %v, want ErrNotFound", err)
	}

	// 切换空间后，跨空间删除返回 404。
	store.SetActiveSpace("user-1", "space-2")
	if err := svc.Delete(context.Background(), "user-1", targetID); !errors.Is(err, recommendation.ErrNotFound) {
		t.Fatalf("cross-space Delete err = %v, want ErrNotFound", err)
	}

	// 切回原空间后可正常删除。
	store.SetActiveSpace("user-1", "space-1")
	if err := svc.Delete(context.Background(), "user-1", targetID); err != nil {
		t.Fatalf("owner Delete failed: %v", err)
	}
}
