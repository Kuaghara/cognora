package assistant_test

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/assistant"
)

func TestMultiTurnResumeInputPreservesTurn1InRedisConvCtx(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, _, aiStub, _, cache := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()

	conv, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "多轮缓存"})
	if err != nil {
		t.Fatal(err)
	}
	var resumeRecent []ai.ChatMessage
	aiStub.setRawHandler(func(_ context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		if req.TurnMode == ai.TurnNewMessage {
			_ = onEvent(ai.HarnessEvent{
				Event:      "input_required",
				Field:      "INPUT",
				ResultJSON: `{"kind":"INPUT","prompt":"你每天能学多久？"}`,
			})
			return nil
		}
		resumeRecent = append([]ai.ChatMessage(nil), req.RecentMessages...)
		_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"已按每天2小时安排高数"}`})
		return nil
	})

	h1, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "请帮我制定高数学习计划", ClientMessageID: "cm-ctx-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, h1)
	if cached, hit, _ := cache.GetConvCtx(ctx, conv.ID); !hit || len(cached.RecentMessages) != 1 {
		t.Fatalf("expected Redis conv_ctx to include Turn 1 msg, got hit=%v msgs=%+v", hit, cached.RecentMessages)
	}

	h2, err := svc.ResumeInput(ctx, "usr-1", conv.ID, h1.RunID, assistant.ResumeInputReq{
		Content: "每天学习2小时", ClientMessageID: "cm-ctx-2",
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, h2)
	if len(resumeRecent) != 1 || resumeRecent[0].Role != "user" || resumeRecent[0].Content != "请帮我制定高数学习计划" {
		t.Fatalf("RESUME_INPUT RecentMessages = %+v, want Turn 1 user message", resumeRecent)
	}
}

func TestSaveMemoryRejectsCrossUserCrossSpaceAndOversizedID(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, _, _, _, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{})
	ctx := context.Background()

	saved, err := svc.SaveMemory(ctx, "usr-1", assistant.SaveMemoryInput{
		ID:          "mem-owner-1",
		MemoryType:  "weak_point",
		ContentJSON: json.RawMessage(`{"topic":"泰勒展开"}`),
	})
	if err != nil || saved.ID != "mem-owner-1" {
		t.Fatalf("SaveMemory(owner) = (%+v, %v)", saved, err)
	}
	if _, err := svc.SaveMemory(ctx, "usr-2", assistant.SaveMemoryInput{
		ID:          "mem-owner-1",
		MemoryType:  "weak_point",
		ContentJSON: json.RawMessage(`{"topic":"恶意覆盖"}`),
	}); !errors.Is(err, apperr.ErrNotFound) {
		t.Fatalf("cross-user SaveMemory error = %v, want 4040", err)
	}
	if _, err := svc.SaveMemory(ctx, "usr-1-sp2", assistant.SaveMemoryInput{
		ID:          "mem-owner-1",
		MemoryType:  "weak_point",
		ContentJSON: json.RawMessage(`{"topic":"跨空间覆盖"}`),
	}); !errors.Is(err, apperr.ErrNotFound) {
		t.Fatalf("cross-space SaveMemory error = %v, want 4040", err)
	}
	if _, err := svc.SaveMemory(ctx, "usr-1", assistant.SaveMemoryInput{
		ID:          strings.Repeat("m", 65),
		MemoryType:  "weak_point",
		ContentJSON: json.RawMessage(`{"k":1}`),
	}); !errors.Is(err, apperr.Invalid("")) {
		t.Fatalf("oversized memory ID error = %v, want 4000", err)
	}
	list, err := svc.ListMemory(ctx, "usr-1", "weak_point", 10)
	if err != nil || len(list) != 1 || !strings.Contains(string(list[0].ContentJSON), "泰勒展开") {
		t.Fatalf("owner memory altered: %+v (%v)", list, err)
	}
}

func TestWaitingCommitFailureClearsActiveRunAndRecords5000(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, repo, aiStub, _, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()

	conv, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "落库解锁"})
	if err != nil {
		t.Fatal(err)
	}
	aiStub.setRawHandler(func(_ context.Context, _ ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		_ = onEvent(ai.HarnessEvent{
			Event:      "input_required",
			Field:      "INPUT",
			ResultJSON: `{"kind":"INPUT","prompt":"补充信息"}`,
		})
		return nil
	})
	repo.FailNextUpdateRunErr = errors.New("lock wait timeout")

	h, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "触发挂起落库失败", ClientMessageID: "cm-wait-fail-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	evs, _ := drainStream(ctx, h)
	if len(evs) == 0 || evs[len(evs)-1].Event != "error" || evs[len(evs)-1].ErrorCode != "5000" {
		t.Fatalf("expected 5000 error event, got %+v", evs)
	}
	run, err := repo.GetRun(ctx, 1, h.RunID)
	if err != nil || run.Status != assistant.RunFailed || run.ErrorCode != "5000" {
		t.Fatalf("failed run = (%+v, %v), want FAILED/5000", run, err)
	}
	cAfter, err := repo.GetConv(ctx, 1, 10, conv.ID)
	if err != nil || cAfter.ActiveRunID != nil {
		t.Fatalf("expected active_run_id cleared after waiting commit failure, got %+v", cAfter.ActiveRunID)
	}

	// Next SendMessage must succeed cleanly instead of hitting 4093.
	aiStub.setRawHandler(func(_ context.Context, _ ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"恢复正常"}`})
		return nil
	})
	hNext, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "重试消息", ClientMessageID: "cm-wait-fail-2",
	})
	if err != nil {
		t.Fatalf("subsequent SendMessage after cleanup failed: %v", err)
	}
	_, _ = drainStream(ctx, hNext)
}

func TestCancelWaitingApprovalEvictsRetainedStreamAndReplaysCancelled(t *testing.T) {
	clk := newSyncClock(time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC))
	svc, _, aiStub, _, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()

	conv, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "取消挂起审批"})
	if err != nil {
		t.Fatal(err)
	}
	aiStub.setRawHandler(func(_ context.Context, _ ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		_ = onEvent(ai.HarnessEvent{
			Event:      "input_required",
			Field:      "APPROVAL",
			ResultJSON: `{"kind":"APPROVAL","toolName":"plan_generate","arguments":{"goal":"英语","dateRange":3}}`,
		})
		return nil
	})
	h, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "制定英语计划", ClientMessageID: "cm-evict-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, h)

	if _, err := svc.CancelRun(ctx, "usr-1", h.RunID); err != nil {
		t.Fatalf("CancelRun(WAITING_APPROVAL) error = %v", err)
	}
	// Subscribe within 60s retention must NOT replay stale input_required; must replay cancelled from DB.
	hSub, err := svc.Subscribe(ctx, "usr-1", h.RunID, 0)
	if err != nil || !hSub.ReplayOnly {
		t.Fatalf("Subscribe after cancel = (%+v, %v), want ReplayOnly=true", hSub, err)
	}
	evs, _ := drainStream(ctx, hSub)
	if len(evs) != 2 || evs[1].Event != "cancelled" {
		t.Fatalf("expected [start, cancelled], got %+v", evs)
	}
}

func TestApprovalAcrossCSTMidnightMatchesPreviewDates(t *testing.T) {
	// 2026-12-04 15:55 UTC == 2026-12-04 23:55 CST (5 minutes before CST midnight).
	clk := newSyncClock(time.Date(2026, 12, 4, 15, 55, 0, 0, time.UTC))
	svc, _, aiStub, plans, _ := setupAssistantEnv(t, clk, assistant.StreamCfg{MergeInterval: 5 * time.Millisecond})
	ctx := context.Background()

	conv, err := svc.CreateConversation(ctx, "usr-1", assistant.CreateConvInput{Title: "跨零点审批"})
	if err != nil {
		t.Fatal(err)
	}
	aiStub.setRawHandler(func(_ context.Context, req ai.ExecuteTurnReq, onEvent func(ai.HarnessEvent) error) error {
		if req.TurnMode == ai.TurnApprovalSummary {
			_ = onEvent(ai.HarnessEvent{Event: "final", ResultJSON: `{"reply":"完成"}`})
			return nil
		}
		_ = onEvent(ai.HarnessEvent{
			Event:      "input_required",
			Field:      "APPROVAL",
			ResultJSON: `{"kind":"APPROVAL","toolName":"plan_generate","arguments":{"goal":"冲刺","dateRange":3}}`,
		})
		return nil
	})
	h, err := svc.SendMessage(ctx, "usr-1", conv.ID, assistant.SendMsgInput{
		Content: "制定3天计划", ClientMessageID: "cm-midnight-1",
	})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = drainStream(ctx, h)

	// Advance 10 minutes into 2026-12-05 00:05 CST (still within 15m approval TTL).
	clk.Advance(10 * time.Minute)
	hSum, err := svc.ResolveApproval(ctx, "usr-1", conv.ID, h.RunID, assistant.ApproveInput{
		Decision: assistant.ActionApprove, SequenceNo: 1,
	})
	if err != nil {
		t.Fatalf("ResolveApproval across midnight error = %v", err)
	}
	_, _ = drainStream(ctx, hSum)
	if len(plans.created) != 1 ||
		plans.created[0].StartDate.Format("2006-01-02") != "2026-12-04" ||
		plans.created[0].EndDate.Format("2006-01-02") != "2026-12-06" {
		t.Fatalf("approved plan dates shifted across midnight: %+v", plans.created)
	}
}
