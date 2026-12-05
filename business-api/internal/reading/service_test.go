package reading_test

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/reading"
	"github.com/Kuaghara/cognora/business-api/internal/reading/readingfake"
)

const (
	matID1 = "01J00000000000000000000001"
	matID2 = "01J00000000000000000000002"
	secID0 = "01J00000000000000000000010"
	secID1 = "01J00000000000000000000011"
	secID2 = "01J00000000000000000000012"
)

type spyQuickAI struct {
	lastReq ai.QuickReaderReq
	events  []ai.HarnessEvent
	err     error
}

func (s *spyQuickAI) QuickReaderChat(
	_ context.Context,
	req ai.QuickReaderReq,
	onEvent func(ai.HarnessEvent) error,
) error {
	s.lastReq = req
	if s.err != nil {
		return s.err
	}
	for _, ev := range s.events {
		if onEvent != nil {
			if err := onEvent(ev); err != nil {
				return err
			}
		}
	}
	return nil
}

func seedFixture(t *testing.T, aiClient reading.QuickAIClient) (*reading.Service, *readingfake.Store) {
	t.Helper()
	now := time.Date(2026, 12, 4, 9, 0, 0, 0, time.UTC)
	clk := &cognorautil.FixedClock{Current: now}
	store := readingfake.New(clk)
	store.SetActiveSpace("user-1", "space-1")
	store.SetActiveSpace("user-2", "space-2")

	store.SeedMaterial("user-1", "space-1", reading.Material{
		PublicID:    matID1,
		Title:       "大学节选",
		Summary:     "格物致知",
		SourceType:  reading.SourceOfficial,
		ParseStatus: reading.StatusReady,
		Version:     1,
		UpdatedAt:   now,
	}, []reading.Section{
		{PublicID: secID0, Index: 0, PageNo: 1, Title: "第一章", Text: "大学之道，在明明德。", Anchor: "sec_001:p1:0-9"},
		{PublicID: secID1, Index: 1, PageNo: 2, Title: "第二章", Text: "所谓治国必先齐其家者。", Anchor: "sec_002:p2:0-11"},
		{PublicID: secID2, Index: 2, PageNo: 3, Title: "第三章", Text: "物格而后知至，知至而后意诚。", Anchor: "sec_003:p3:0-13"},
	}, reading.Progress{
		MaterialID: matID1,
		SectionID:  secID0,
		Anchor:     "sec_001:p1:0-9",
		Percent:    33.3,
		UpdatedAt:  now,
	})

	store.SeedMaterial("user-1", "space-other", reading.Material{
		PublicID:    matID2,
		Title:       "其他空间资料",
		SourceType:  reading.SourceOfficial,
		ParseStatus: reading.StatusReady,
		Version:     1,
		UpdatedAt:   now,
	}, []reading.Section{
		{PublicID: secID0, Index: 0, PageNo: 1, Title: "其他", Text: "仅限其他空间", Anchor: "sec_001:p1:0-6"},
	}, reading.Progress{MaterialID: matID2})

	svc, err := reading.NewService(reading.Deps{
		Repo:   store,
		Spaces: store,
		AI:     aiClient,
	})
	if err != nil {
		t.Fatalf("NewService failed: %v", err)
	}
	return svc, store
}

func TestListGetContentAndProgress(t *testing.T) {
	svc, store := seedFixture(t, nil)

	page, err := svc.ListMaterials(context.Background(), "user-1", 1, 20)
	if err != nil {
		t.Fatalf("ListMaterials failed: %v", err)
	}
	if store.SyncCount != 1 || len(page.Items) != 1 || page.Items[0].PublicID != matID1 {
		t.Fatalf("unexpected page: %+v, sync=%d", page, store.SyncCount)
	}

	mat, err := svc.GetMaterial(context.Background(), "user-1", matID1)
	if err != nil || mat.Title != "大学节选" {
		t.Fatalf("GetMaterial = %+v, err=%v", mat, err)
	}

	// 按锚点定位中间章节，验证前后邻接章节完整返回。
	content, err := svc.GetContent(context.Background(), "user-1", matID1, "sec_002:p2:0-11", nil)
	if err != nil {
		t.Fatalf("GetContent by anchor failed: %v", err)
	}
	if content.Previous == nil || content.Previous.Index != 0 ||
		content.Current.Index != 1 ||
		content.Next == nil || content.Next.Index != 2 {
		t.Fatalf("unexpected content neighbors: %+v", content)
	}

	// 按下标定位首章。
	idx0 := 0
	first, err := svc.GetContent(context.Background(), "user-1", matID1, "", &idx0)
	if err != nil || first.Previous != nil || first.Current.Index != 0 || first.Next == nil {
		t.Fatalf("GetContent by index = %+v, err=%v", first, err)
	}

	// GET/PUT 阅读进度。
	prog, err := svc.GetProgress(context.Background(), "user-1", matID1)
	if err != nil || prog.Percent != 33.3 {
		t.Fatalf("GetProgress = %+v, err=%v", prog, err)
	}
	updated, err := svc.SaveProgress(context.Background(), "user-1", matID1, reading.ProgressInput{
		Anchor:  "sec_003:p3:0-13",
		Percent: 88.5,
	})
	if err != nil || updated.ProgressPercent != 88.5 {
		t.Fatalf("SaveProgress = %+v, err=%v", updated, err)
	}
	progAfter, err := svc.GetProgress(context.Background(), "user-1", matID1)
	if err != nil || progAfter.Anchor != "sec_003:p3:0-13" || progAfter.Percent != 88.5 {
		t.Fatalf("GetProgress after save = %+v, err=%v", progAfter, err)
	}
}

func TestReadingPermissionsAndIsolation(t *testing.T) {
	svc, _ := seedFixture(t, nil)
	badIdx := 9

	cases := []struct {
		name    string
		run     func() error
		wantErr error
	}{
		{
			name:    "empty actor",
			run:     func() error { _, err := svc.ListMaterials(context.Background(), "", 1, 20); return err },
			wantErr: reading.ErrInvalidActor,
		},
		{
			name:    "no active space",
			run:     func() error { _, err := svc.GetMaterial(context.Background(), "user-none", matID1); return err },
			wantErr: apperr.ErrNoActiveSpace,
		},
		{
			name:    "cross-user material blocked",
			run:     func() error { _, err := svc.GetMaterial(context.Background(), "user-2", matID1); return err },
			wantErr: reading.ErrMaterialNotFound,
		},
		{
			name:    "cross-space material blocked",
			run:     func() error { _, err := svc.GetMaterial(context.Background(), "user-1", matID2); return err },
			wantErr: reading.ErrMaterialNotFound,
		},
		{
			name:    "invalid material id format",
			run:     func() error { _, err := svc.GetMaterial(context.Background(), "user-1", "bad-id"); return err },
			wantErr: reading.ErrMaterialNotFound,
		},
		{
			name: "missing anchor",
			run: func() error {
				_, err := svc.GetContent(context.Background(), "user-1", matID1, "sec_999:p9:0-1", nil)
				return err
			},
			wantErr: reading.ErrSectionNotFound,
		},
		{
			name: "out of range section index",
			run: func() error {
				_, err := svc.GetContent(context.Background(), "user-1", matID1, "", &badIdx)
				return err
			},
			wantErr: reading.ErrSectionNotFound,
		},
		{
			name: "progress percent out of range",
			run: func() error {
				_, err := svc.SaveProgress(context.Background(), "user-1", matID1, reading.ProgressInput{
					Anchor:  "sec_001:p1:0-9",
					Percent: 101,
				})
				return err
			},
			wantErr: reading.ErrInvalidInput,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if err := tc.run(); !errors.Is(err, tc.wantErr) {
				t.Fatalf("err = %v, want %v", err, tc.wantErr)
			}
		})
	}
}

func TestStreamQuickAIStatelessForwarding(t *testing.T) {
	spy := &spyQuickAI{
		events: []ai.HarnessEvent{
			{Event: "start", RequestID: "req-q1", Seq: 1},
			{Event: "delta", RequestID: "req-q1", Seq: 2, Field: "reply", Delta: "治国以齐家为本。"},
			{Event: "final", RequestID: "req-q1", Seq: 3, ResultJSON: `{"reply":"治国以齐家为本。"}`},
			{Event: "done", RequestID: "req-q1", Seq: 4},
		},
	}
	svc, _ := seedFixture(t, spy)

	var streamed []reading.StreamEvent
	res, err := svc.StreamQuickAI(context.Background(), "user-1", matID1, reading.QuickAIInput{
		Anchor:       "sec_002:p2:0-11",
		SelectedText: "治国必先齐其家",
		Action:       reading.ActionExplain,
		Question:     "再通俗一点解释",
		Messages: []reading.ChatMessage{
			{Role: "user", Content: "先帮我概括这段话"},
			{Role: "assistant", Content: "这段讲的是家国顺序。"},
		},
	}, func(ev reading.StreamEvent) error {
		streamed = append(streamed, ev)
		return nil
	})
	if err != nil {
		t.Fatalf("StreamQuickAI failed: %v", err)
	}
	if res.Reply != "治国以齐家为本。" || res.Action != reading.ActionExplain || len(streamed) != 4 {
		t.Fatalf("unexpected quick AI result: res=%+v events=%d", res, len(streamed))
	}
	// 验证前后各 1 段上下文与客户端浮窗历史完整透传给 ai.QuickReaderChat。
	if spy.lastReq.ContextBefore != "大学之道，在明明德。" ||
		spy.lastReq.ContextAfter != "物格而后知至，知至而后意诚。" ||
		spy.lastReq.SelectedText != "治国必先齐其家" ||
		len(spy.lastReq.HistoryMessages) != 2 ||
		spy.lastReq.HistoryMessages[1].Role != "assistant" {
		t.Fatalf("unexpected forwarded QuickReaderReq: %+v", spy.lastReq)
	}
}

func TestStreamQuickAIValidation(t *testing.T) {
	svc, _ := seedFixture(t, &spyQuickAI{})

	// 验证校验边界：选段不属于锚点、跨用户、非法 action/role、CUSTOM 缺问题。
	badCases := []struct {
		name    string
		userID  string
		input   reading.QuickAIInput
		wantErr error
	}{
		{
			name:   "selection mismatch",
			userID: "user-1",
			input: reading.QuickAIInput{
				Anchor:       "sec_002:p2:0-11",
				SelectedText: "这段话并不在第二章中",
				Action:       reading.ActionExplain,
			},
			wantErr: reading.ErrSelectionMismatch,
		},
		{
			name:   "cross-user quick ai denied",
			userID: "user-2",
			input: reading.QuickAIInput{
				Anchor:       "sec_002:p2:0-11",
				SelectedText: "治国",
				Action:       reading.ActionExplain,
			},
			wantErr: reading.ErrMaterialNotFound,
		},
		{
			name:   "invalid action",
			userID: "user-1",
			input: reading.QuickAIInput{
				Anchor:       "sec_002:p2:0-11",
				SelectedText: "治国",
				Action:       "SAVE_TO_ASSISTANT",
			},
			wantErr: reading.ErrInvalidInput,
		},
		{
			name:   "custom requires question",
			userID: "user-1",
			input: reading.QuickAIInput{
				Anchor:       "sec_002:p2:0-11",
				SelectedText: "治国",
				Action:       reading.ActionCustom,
				Question:     " ",
			},
			wantErr: reading.ErrInvalidInput,
		},
		{
			name:   "invalid history role",
			userID: "user-1",
			input: reading.QuickAIInput{
				Anchor:       "sec_002:p2:0-11",
				SelectedText: "治国",
				Action:       reading.ActionExplain,
				Messages:     []reading.ChatMessage{{Role: "system", Content: "inject"}},
			},
			wantErr: reading.ErrInvalidInput,
		},
	}
	for _, tc := range badCases {
		t.Run(tc.name, func(t *testing.T) {
			if _, err := svc.StreamQuickAI(context.Background(), tc.userID, matID1, tc.input, nil); !errors.Is(err, tc.wantErr) {
				t.Fatalf("err = %v, want %v", err, tc.wantErr)
			}
		})
	}
}

func TestStreamQuickAIErrorAndCancelledTrapped(t *testing.T) {
	t.Run("traps harness error event without forwarding", func(t *testing.T) {
		spy := &spyQuickAI{
			events: []ai.HarnessEvent{
				{Event: "delta", Delta: "部分内容"},
				{Event: "error", ErrorCode: "5020", ErrorMessage: "upstream failed"},
			},
		}
		svc, _ := seedFixture(t, spy)
		var got []reading.StreamEvent
		_, err := svc.StreamQuickAI(context.Background(), "user-1", matID1, reading.QuickAIInput{
			Anchor:       "sec_002:p2:0-11",
			SelectedText: "治国必先齐其家",
			Action:       reading.ActionExplain,
		}, func(ev reading.StreamEvent) error {
			got = append(got, ev)
			return nil
		})
		var bizErr *apperr.Error
		if !errors.As(err, &bizErr) || bizErr.Code != apperr.CodeUpstreamFailed {
			t.Fatalf("err = %v, want CodeUpstreamFailed", err)
		}
		for _, ev := range got {
			if ev.Event == "error" || ev.Event == "final" || ev.Event == "done" {
				t.Fatalf("unexpected terminal event forwarded: %+v", got)
			}
		}
	})

	t.Run("traps harness cancelled event", func(t *testing.T) {
		spy := &spyQuickAI{
			events: []ai.HarnessEvent{{Event: "cancelled"}},
		}
		svc, _ := seedFixture(t, spy)
		var got []reading.StreamEvent
		_, err := svc.StreamQuickAI(context.Background(), "user-1", matID1, reading.QuickAIInput{
			Anchor:       "sec_002:p2:0-11",
			SelectedText: "治国必先齐其家",
			Action:       reading.ActionExplain,
		}, func(ev reading.StreamEvent) error {
			got = append(got, ev)
			return nil
		})
		if !errors.Is(err, context.Canceled) {
			t.Fatalf("err = %v, want context.Canceled", err)
		}
		if len(got) != 0 {
			t.Fatalf("expected zero forwarded events on cancelled, got %+v", got)
		}
	})
}
