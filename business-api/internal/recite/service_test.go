package recite_test

import (
	"context"
	"errors"
	"io"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
	"github.com/Kuaghara/cognora/business-api/internal/recite/recitefake"
	"github.com/Kuaghara/cognora/business-api/internal/redis"
	"github.com/Kuaghara/cognora/business-api/internal/redis/redisfake"
)

type spyReciteAI struct {
	reviewCalls atomic.Int32
	closeSent   atomic.Bool
	closed      atomic.Bool
	finishErr   error
	reviewEvs   []ai.FeatureEvent
	reviewErr   error
	asrChunks   []ai.ASRChunk
}

func (s *spyReciteAI) OpenASRStream(context.Context) (ai.ASRStreamClient, error) {
	return &spyASRStream{parent: s, chunks: s.asrChunks}, nil
}

func (s *spyReciteAI) TranscribeASR(context.Context, ai.ASRReq) (ai.ASRResp, error) {
	return ai.ASRResp{Text: "fallback"}, nil
}

func (s *spyReciteAI) ReciteReview(
	_ context.Context,
	_ ai.ReciteReviewReq,
	onEvent func(ai.FeatureEvent) error,
) error {
	s.reviewCalls.Add(1)
	if s.reviewErr != nil {
		return s.reviewErr
	}
	for _, ev := range s.reviewEvs {
		if onEvent != nil {
			if err := onEvent(ev); err != nil {
				return err
			}
		}
	}
	return nil
}

type spyASRStream struct {
	parent    *spyReciteAI
	chunks    []ai.ASRChunk
	idx       int
	done      chan struct{}
	closeOnce sync.Once
}

func (s *spyASRStream) SendStart(ai.ASRStart) error {
	s.done = make(chan struct{})
	return nil
}

func (s *spyASRStream) SendChunk(string, []byte) error { return nil }

func (s *spyASRStream) Finish(string) error {
	if s.parent.finishErr != nil {
		// 故意不触发 signalDone，验证 Finish 失败时 StreamAudio 必须先调用 Close 再 Wait。
		return s.parent.finishErr
	}
	s.parent.closeSent.Store(true)
	s.signalDone()
	return nil
}

func (s *spyASRStream) Close() error {
	s.parent.closed.Store(true)
	s.signalDone()
	return nil
}

func (s *spyASRStream) signalDone() {
	if s.done != nil {
		s.closeOnce.Do(func() { close(s.done) })
	}
}

func (s *spyASRStream) Recv() (ai.ASRChunk, error) {
	if s.idx < len(s.chunks) {
		out := s.chunks[s.idx]
		s.idx++
		return out, nil
	}
	if s.done != nil {
		<-s.done
	}
	return ai.ASRChunk{}, io.EOF
}

type reciteTestEnv struct {
	svc     *recite.Service
	repo    *recitefake.Repo
	tickets *redisfake.Fake
	ai      *spyReciteAI
	clk     *cognorautil.FixedClock
}

func newReciteEnv(t *testing.T) *reciteTestEnv {
	t.Helper()
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	repo := recitefake.New()
	repo.SetActiveSpace("user-1", "space-1")
	tickets := redisfake.New(clk)
	conf := 0.92
	aiSpy := &spyReciteAI{
		asrChunks: []ai.ASRChunk{
			{Sequence: 1, Text: "天地", Confidence: &conf, IsFinal: false},
			{Sequence: 2, Text: "天弟玄黄", Confidence: &conf, IsFinal: true},
		},
		reviewEvs: []ai.FeatureEvent{
			{Event: "progress", Stage: "review"},
			{Event: "delta", Field: "suggestion", Delta: "注意同音字"},
			{
				Event:      "final",
				ResultJSON: `{"suggestion":"注意“地”与“弟”的字形区分，整体背诵流畅。","suggestionSource":"SERVER_AI"}`,
			},
			{Event: "done"},
		},
	}
	svc, err := recite.NewService(recite.Deps{
		Repo:    repo,
		Spaces:  repo,
		Tickets: tickets,
		AI:      aiSpy,
		Clock:   clk,
	})
	if err != nil {
		t.Fatalf("NewService() err = %v", err)
	}
	return &reciteTestEnv{svc: svc, repo: repo, tickets: tickets, ai: aiSpy, clk: clk}
}

func TestArticleCRUDAndIsolation(t *testing.T) {
	ctx := context.Background()
	env := newReciteEnv(t)

	art, err := env.svc.CreateArticle(ctx, "user-1", recite.CreateArticleIn{
		Title:   "千字文节选",
		Content: "天地玄黄，宇宙洪荒。",
	})
	if err != nil {
		t.Fatalf("CreateArticle() err = %v", err)
	}

	newTitle := "千字文第一章"
	updated, err := env.svc.UpdateArticle(ctx, "user-1", art.PublicID, recite.UpdateArticleIn{
		Title: &newTitle,
	})
	if err != nil || updated.Title != newTitle {
		t.Fatalf("UpdateArticle() = (%+v, %v)", updated, err)
	}

	page, err := env.svc.ListArticles(ctx, "user-1", recite.ArticleFilter{Page: 1, Size: 10})
	if err != nil || page.Total != 1 {
		t.Fatalf("ListArticles() = (%+v, %v)", page, err)
	}

	// 跨用户访问必须隔离返回 4040。
	env.repo.SetActiveSpace("user-2", "space-2")
	if _, err := env.svc.GetArticle(ctx, "user-2", art.PublicID); !errors.Is(err, recite.ErrNotFound) {
		t.Fatalf("cross-user GetArticle err = %v, want ErrNotFound", err)
	}

	if err := env.svc.DeleteArticle(ctx, "user-1", art.PublicID); err != nil {
		t.Fatalf("DeleteArticle() err = %v", err)
	}
	if _, err := env.svc.GetArticle(ctx, "user-1", art.PublicID); !errors.Is(err, recite.ErrNotFound) {
		t.Fatalf("deleted GetArticle err = %v, want ErrNotFound", err)
	}
}

func TestWSTicketSingleUseGETDELAndStreamAudio(t *testing.T) {
	ctx := context.Background()
	env := newReciteEnv(t)

	art, err := env.svc.CreateArticle(ctx, "user-1", recite.CreateArticleIn{
		Title:   "千字文",
		Content: "天地玄黄",
	})
	if err != nil {
		t.Fatal(err)
	}
	sess, err := env.svc.StartCheck(ctx, "user-1", art.PublicID)
	if err != nil {
		t.Fatal(err)
	}

	rawTok := "one-time-ws-ticket-secret"
	if err := env.tickets.IssueWSTicket(ctx, cognorautil.SHA256Hex(rawTok), redis.WSTicket{
		UserID:     "user-1",
		SpaceID:    "space-1",
		Purpose:    recite.WSPurposeRecite,
		ResourceID: sess.SessionID,
	}); err != nil {
		t.Fatal(err)
	}

	// 首次消费成功。
	info, err := env.svc.ConsumeWSTicket(ctx, rawTok, sess.SessionID)
	if err != nil || info.UserID != "user-1" || info.ResourceID != sess.SessionID {
		t.Fatalf("ConsumeWSTicket() = (%+v, %v)", info, err)
	}
	// 二次消费必须原子失败返回 4012。
	if _, err := env.svc.ConsumeWSTicket(ctx, rawTok, sess.SessionID); !errors.Is(err, recite.ErrWSTicketInvalid) {
		t.Fatalf("second ConsumeWSTicket() err = %v, want ErrWSTicketInvalid (4012)", err)
	}

	// 流式推送音频分片，验证 CloseSend 与自动写回 transcript。
	ch := make(chan []byte, 2)
	ch <- []byte("pcm-chunk-1")
	ch <- []byte("pcm-chunk-2")
	close(ch)
	var partials []recite.ASRPartial
	asr, err := env.svc.StreamAudio(ctx, info, recite.ASRStreamMeta{MimeType: "audio/wav"}, ch,
		func(p recite.ASRPartial) error {
			partials = append(partials, p)
			return nil
		})
	if err != nil {
		t.Fatalf("StreamAudio() err = %v", err)
	}
	if !env.ai.closeSent.Load() || asr.Text != "天弟玄黄" || len(partials) != 2 {
		t.Fatalf("unexpected stream result: closeSent=%v asr=%+v partials=%d",
			env.ai.closeSent.Load(), asr, len(partials))
	}

	// 超过 10 MB 音频必须拒绝。
	bigCh := make(chan []byte, 1)
	bigCh <- make([]byte, recite.MaxAudioBytes+1)
	close(bigCh)
	_, err = env.svc.StreamAudio(ctx, info, recite.ASRStreamMeta{}, bigCh, nil)
	if !errors.Is(err, recite.ErrAudioTooLarge) {
		t.Fatalf("oversized audio err = %v, want ErrAudioTooLarge", err)
	}
}

func TestStreamAudioFinishErrorClosesBeforeWait(t *testing.T) {
	ctx := context.Background()
	env := newReciteEnv(t)
	art, err := env.svc.CreateArticle(ctx, "user-1", recite.CreateArticleIn{
		Title:   "千字文",
		Content: "天地玄黄",
	})
	if err != nil {
		t.Fatal(err)
	}
	sess, err := env.svc.StartCheck(ctx, "user-1", art.PublicID)
	if err != nil {
		t.Fatal(err)
	}
	wantErr := errors.New("close-send failed")
	env.ai.finishErr = wantErr

	ch := make(chan []byte, 1)
	ch <- []byte("pcm-chunk")
	close(ch)
	_, err = env.svc.StreamAudio(ctx, recite.WSTicketInfo{
		UserID:     "user-1",
		SpaceID:    "space-1",
		ResourceID: sess.SessionID,
	}, recite.ASRStreamMeta{MimeType: "audio/wav"}, ch, nil)
	if !errors.Is(err, wantErr) {
		t.Fatalf("StreamAudio() err = %v, want %v", err, wantErr)
	}
	if !env.ai.closed.Load() {
		t.Fatal("expected stream.Close() called before Wait on Finish error")
	}
}

func TestReciteReviewBandAndConfirmGuards(t *testing.T) {
	ctx := context.Background()

	cases := []struct {
		name         string
		target       string
		asr          string
		wantSource   recite.SuggestionSource
		wantAICalls  int32
		wantLowAcc   bool
		wantAccRange [2]float64
	}{
		{
			name:         "低于 85% 不触发 AI 复核（RULE）",
			target:       "甲乙丙丁",
			asr:          "甲乙",
			wantSource:   recite.SuggestionRule,
			wantAICalls:  0,
			wantLowAcc:   true,
			wantAccRange: [2]float64{49, 51},
		},
		{
			name:         "85..95% 区间触发 AI 语义复核且不改分（SERVER_AI）",
			target:       "天地玄黄",
			asr:          "天弟玄黄",
			wantSource:   recite.SuggestionServerAI,
			wantAICalls:  1,
			wantLowAcc:   false,
			wantAccRange: [2]float64{93.75, 93.75},
		},
		{
			name:         "高于等于 95% 不触发 AI 复核（RULE）",
			target:       "天地玄黄",
			asr:          "天地玄黄",
			wantSource:   recite.SuggestionRule,
			wantAICalls:  0,
			wantLowAcc:   false,
			wantAccRange: [2]float64{100, 100},
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			env := newReciteEnv(t)
			sessID := runCheckSetup(t, ctx, env, tc.target, tc.asr)
			res, err := env.svc.FinishCheckStream(ctx, "user-1", sessID, nil)
			if err != nil {
				t.Fatalf("FinishCheckStream() err = %v", err)
			}
			if res.SuggestionSource != tc.wantSource || env.ai.reviewCalls.Load() != tc.wantAICalls {
				t.Fatalf("source=%s calls=%d, want %s/%d",
					res.SuggestionSource, env.ai.reviewCalls.Load(), tc.wantSource, tc.wantAICalls)
			}
			if res.LowAccuracy != tc.wantLowAcc ||
				res.Accuracy < tc.wantAccRange[0] || res.Accuracy > tc.wantAccRange[1] {
				t.Fatalf("lowAcc=%v acc=%v, want %v in %v",
					res.LowAccuracy, res.Accuracy, tc.wantLowAcc, tc.wantAccRange)
			}
			verifyConfirmFlow(t, ctx, env, sessID, tc.wantLowAcc)
		})
	}
}

func runCheckSetup(t *testing.T, ctx context.Context, env *reciteTestEnv, target, asr string) string {
	t.Helper()
	art, err := env.svc.CreateArticle(ctx, "user-1", recite.CreateArticleIn{
		Title:   "测试文章",
		Content: target,
	})
	if err != nil {
		t.Fatal(err)
	}
	sess, err := env.svc.StartCheck(ctx, "user-1", art.PublicID)
	if err != nil {
		t.Fatal(err)
	}
	if err := env.svc.SubmitTranscript(ctx, "user-1", sess.SessionID, recite.ASRResult{
		Text:       asr,
		Confidence: 0.9,
	}); err != nil {
		t.Fatal(err)
	}
	return sess.SessionID
}

func verifyConfirmFlow(t *testing.T, ctx context.Context, env *reciteTestEnv, sessID string, lowAcc bool) {
	t.Helper()
	if lowAcc {
		_, err := env.svc.ConfirmCheck(ctx, "user-1", sessID, recite.ConfirmIn{
			IdempotencyKey: "k-1",
			Confirmed:      false,
		})
		if !errors.Is(err, recite.ErrConfirmRequired) {
			t.Fatalf("unconfirmed low accuracy err = %v, want ErrConfirmRequired", err)
		}
	}
	rec1, err := env.svc.ConfirmCheck(ctx, "user-1", sessID, recite.ConfirmIn{
		IdempotencyKey: "k-confirm-1",
		Confirmed:      true,
	})
	if err != nil {
		t.Fatalf("ConfirmCheck() err = %v", err)
	}
	rec2, err := env.svc.ConfirmCheck(ctx, "user-1", sessID, recite.ConfirmIn{
		IdempotencyKey: "k-confirm-1",
		Confirmed:      true,
	})
	if err != nil || rec2.PublicID != rec1.PublicID {
		t.Fatalf("idempotent replay = (%+v, %v), want %s", rec2, err, rec1.PublicID)
	}
}
