package wrongbook_test

import (
	"context"
	"errors"
	"testing"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/ai/aifake"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook"
	"github.com/Kuaghara/cognora/business-api/internal/wrongbook/wrongbookfake"
)

func newWrongBookEnv(t *testing.T) (*wrongbook.Service, *wrongbookfake.Repo, *aifake.Fake) {
	t.Helper()
	repo := wrongbookfake.New()
	repo.SetActiveSpace("user-1", "space-1")
	repo.SetUserNumber("user-1", 12)
	aiSvc := aifake.New()
	svc, err := wrongbook.NewService(wrongbook.Deps{
		Repo:   repo,
		Spaces: repo,
		AI:     aiSvc,
	})
	if err != nil {
		t.Fatalf("NewService() err = %v", err)
	}
	return svc, repo, aiSvc
}

func TestWrongBookCRUDDedupAndKnowledgeTags(t *testing.T) {
	ctx := context.Background()
	svc, repo, _ := newWrongBookEnv(t)

	// 1. PhotoAdd 直接落库（不依赖任何 Redis TTL），格式为 0012_0001。
	first, err := svc.AddFromPhoto(ctx, "user-1", wrongbook.PhotoAddIn{
		ItemID:         "photo_rec_01",
		SourceRecordID: "prob_01",
		KnowledgeTag:   "微积分",
		QuestionText:   "求 sin(x)/x 极限",
		WrongAnswer:    "0",
		CorrectAnswer:  "1",
		Priority:       4,
	})
	if err != nil {
		t.Fatalf("AddFromPhoto() err = %v", err)
	}
	if first.PublicID != "0012_0001" || first.ErrorCount != 1 || first.Source != wrongbook.SourcePhoto {
		t.Fatalf("unexpected first entry: %+v", first)
	}

	// 2. 同源 (user_id, item_id) 重复加入必须合并并递增 error_count 与 knowledge_tags.wrong_count。
	merged, err := svc.AddFromPhoto(ctx, "user-1", wrongbook.PhotoAddIn{
		ItemID:         "photo_rec_01",
		SourceRecordID: "prob_01",
		KnowledgeTag:   "微积分",
		QuestionText:   "求 sin(x)/x 极限",
		WrongAnswer:    "inf",
		CorrectAnswer:  "1",
		Priority:       5,
	})
	if err != nil {
		t.Fatalf("merge AddFromPhoto() err = %v", err)
	}
	if merged.PublicID != first.PublicID || merged.ErrorCount != 2 || merged.Priority != 5 {
		t.Fatalf("expected dedup merge with error_count=2, got %+v", merged)
	}

	tags, err := svc.ListKnowledgeTags(ctx, "user-1")
	if err != nil || len(tags) != 1 || tags[0].WrongCount != 2 {
		t.Fatalf("ListKnowledgeTags() = (%+v, %v)", tags, err)
	}

	// 3. 手工新增与背诵新增 + 默认标签与优先级。
	manual, err := svc.AddManual(ctx, "user-1", wrongbook.ManualAddIn{
		QuestionText: "解释 CAP 定理",
	})
	if err != nil || manual.KnowledgeTag != wrongbook.DefaultTag || manual.Priority != 3 {
		t.Fatalf("AddManual() = (%+v, %v)", manual, err)
	}
	reciteItem, err := svc.AddFromRecite(ctx, "user-1", wrongbook.ReciteAddIn{
		ItemID:         "recite_01",
		SourceRecordID: "rec_01",
		KnowledgeTag:   "古诗词",
		QuestionText:   "天地玄黄",
		WrongAnswer:    "天弟玄黄",
		CorrectAnswer:  "天地玄黄",
	})
	if err != nil || reciteItem.Source != wrongbook.SourceRecite {
		t.Fatalf("AddFromRecite() = (%+v, %v)", reciteItem, err)
	}

	// 4. 分页列表、按知识点筛选与 ToolQuery。
	page, err := svc.List(ctx, "user-1", wrongbook.ListFilter{
		Page:         1,
		Size:         10,
		KnowledgeTag: "微积分",
	})
	if err != nil || page.Total != 1 || page.Items[0].PublicID != first.PublicID {
		t.Fatalf("List(filtered) = (%+v, %v)", page, err)
	}
	queried, err := svc.QueryWrongBook(ctx, "user-1", wrongbook.ToolQuery{
		Sort:  wrongbook.SortPriority,
		Limit: 2,
	})
	if err != nil || len(queried) != 2 || queried[0].Priority != 5 {
		t.Fatalf("QueryWrongBook() = (%+v, %v)", queried, err)
	}

	// 5. 更新与软删除 + 跨用户/跨空间隔离。
	newPrio := 2
	newTag := "高数极限"
	updated, err := svc.Update(ctx, "user-1", first.PublicID, wrongbook.UpdateIn{
		KnowledgeTag: &newTag,
		Priority:     &newPrio,
	})
	if err != nil || updated.KnowledgeTag != newTag || updated.Priority != 2 {
		t.Fatalf("Update() = (%+v, %v)", updated, err)
	}

	repo.SetActiveSpace("user-2", "space-2")
	if _, err := svc.Get(ctx, "user-2", first.PublicID); !errors.Is(err, wrongbook.ErrNotFound) {
		t.Fatalf("cross-user Get err = %v, want ErrNotFound", err)
	}
	repo.SetActiveSpace("user-1", "space-other")
	if _, err := svc.Get(ctx, "user-1", first.PublicID); !errors.Is(err, wrongbook.ErrNotFound) {
		t.Fatalf("cross-space Get err = %v, want ErrNotFound", err)
	}
	repo.SetActiveSpace("user-1", "space-1")
	if err := svc.Delete(ctx, "user-1", first.PublicID); err != nil {
		t.Fatalf("Delete() err = %v", err)
	}
	if _, err := svc.Get(ctx, "user-1", first.PublicID); !errors.Is(err, wrongbook.ErrNotFound) {
		t.Fatalf("deleted Get err = %v, want ErrNotFound", err)
	}
}

func TestWrongBookValidationAndRangeExhaustion(t *testing.T) {
	ctx := context.Background()
	svc, repo, _ := newWrongBookEnv(t)

	// 优先级越界返回 4000。
	if _, err := svc.AddManual(ctx, "user-1", wrongbook.ManualAddIn{
		QuestionText: "test",
		Priority:     6,
	}); !errors.Is(err, wrongbook.ErrInvalidInput) {
		t.Fatalf("invalid priority err = %v, want ErrInvalidInput", err)
	}

	// 分段超过 9999 返回 4098。
	repo.SetActiveSpace("user-big", "space-big")
	repo.SetUserNumber("user-big", 10000)
	if _, err := svc.AddManual(ctx, "user-big", wrongbook.ManualAddIn{
		QuestionText: "overflow",
	}); !errors.Is(err, wrongbook.ErrPublicIDRange) {
		t.Fatalf("overflow id err = %v, want ErrPublicIDRange (4098)", err)
	}
}

func TestWrongBookOCRCleanupThresholdAndConfirm(t *testing.T) {
	ctx := context.Background()

	cases := []struct {
		name            string
		resp            ai.CorrectTextResp
		wantAutoApplied bool
		wantNeedsConf   bool
		wantStoredText  string
	}{
		{
			name: "confidence >= 0.90 且仅低风险类型时自动应用写回",
			resp: ai.CorrectTextResp{
				RawText:       "求2x十3=7的解",
				CorrectedText: "求2x+3=7的解",
				Corrections:   []ai.TextCorrection{{From: "十", To: "+", Type: "CORRECTION_TYPE_TYPO"}},
				Confidence:    0.92,
			},
			wantAutoApplied: true,
			wantNeedsConf:   false,
			wantStoredText:  "求2x+3=7的解",
		},
		{
			name: "confidence < 0.90 时不落库并返回 diff 待用户确认",
			resp: ai.CorrectTextResp{
				RawText:           "求2x十3=7的解",
				CorrectedText:     "求2x+3=7的解",
				Corrections:       []ai.TextCorrection{{From: "十", To: "+", Type: "TYPO"}},
				Confidence:        0.89,
				NeedsConfirmation: true,
			},
			wantAutoApplied: false,
			wantNeedsConf:   true,
			wantStoredText:  "求2x十3=7的解",
		},
		{
			name: "包含非白名单修改类型时即使高置信度也不自动应用",
			resp: ai.CorrectTextResp{
				RawText:       "求2x十3=7的解",
				CorrectedText: "求3x+3=7的解",
				Corrections:   []ai.TextCorrection{{From: "2x", To: "3x", Type: "SEMANTIC_REWRITE"}},
				Confidence:    0.98,
			},
			wantAutoApplied: false,
			wantNeedsConf:   true,
			wantStoredText:  "求2x十3=7的解",
		},
		{
			name: "修正项列表为空但正文被改动时禁止静默自动应用",
			resp: ai.CorrectTextResp{
				RawText:       "求2x十3=7的解",
				CorrectedText: "求2x+3=7的解",
				Corrections:   []ai.TextCorrection{},
				Confidence:    0.96,
			},
			wantAutoApplied: false,
			wantNeedsConf:   true,
			wantStoredText:  "求2x十3=7的解",
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			assertCleanupCase(t, ctx, tc.resp, tc.wantAutoApplied, tc.wantNeedsConf, tc.wantStoredText)
		})
	}
}

func assertCleanupCase(
	t *testing.T,
	ctx context.Context,
	resp ai.CorrectTextResp,
	wantAuto, wantConfirm bool,
	wantStored string,
) {
	t.Helper()
	svc, _, aiSvc := newWrongBookEnv(t)
	entry, err := svc.AddFromPhoto(ctx, "user-1", wrongbook.PhotoAddIn{
		ItemID:         "photo_clean_1",
		SourceRecordID: "src_1",
		QuestionText:   "求2x十3=7的解",
	})
	if err != nil {
		t.Fatal(err)
	}
	aiSvc.CorrectResp = resp
	res, err := svc.CleanupOCR(ctx, "user-1", wrongbook.CleanupIn{
		RawText:        "求2x十3=7的解",
		SourceRecordID: "src_1",
		TextKind:       wrongbook.KindQuestion,
	})
	if err != nil {
		t.Fatalf("CleanupOCR() err = %v", err)
	}
	if res.AutoApplied != wantAuto || res.NeedsConfirmation != wantConfirm {
		t.Fatalf("got autoApplied=%v needsConf=%v, want %v/%v",
			res.AutoApplied, res.NeedsConfirmation, wantAuto, wantConfirm)
	}
	loaded, err := svc.Get(ctx, "user-1", entry.PublicID)
	if err != nil || loaded.QuestionText != wantStored {
		t.Fatalf("stored questionText = (%q, %v), want %q", loaded.QuestionText, err, wantStored)
	}
	if wantConfirm {
		ok, err := svc.ConfirmCleanup(ctx, "user-1", wrongbook.ConfirmCleanupIn{
			SourceRecordID: "src_1",
			CorrectedText:  res.CorrectedText,
		})
		if err != nil || !ok {
			t.Fatalf("ConfirmCleanup() = (%v, %v)", ok, err)
		}
		after, err := svc.Get(ctx, "user-1", entry.PublicID)
		if err != nil || after.QuestionText != res.CorrectedText {
			t.Fatalf("after ConfirmCleanup = (%q, %v), want %q", after.QuestionText, err, res.CorrectedText)
		}
	}
}
