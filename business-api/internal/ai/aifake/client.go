// Package aifake 提供严格隔离的 ai-service 内存替身，供下游业务包单元测试使用。
package aifake

import (
	"context"
	"io"
	"sync"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
)

var _ ai.Service = (*Fake)(nil)

// Fake 模拟 ai.Service 全部流式与一元接口，并记录调用入参供断言。
type Fake struct {
	mu           sync.Mutex
	HealthErr    error
	TurnEvents   []ai.HarnessEvent
	TurnErr      error
	ReportEvents []ai.HarnessEvent
	ReaderEvents []ai.HarnessEvent
	RecResp      ai.RecommendResp
	RecErr       error
	CorrectResp  ai.CorrectTextResp
	CorrectErr   error
	OCRResp      ai.OCRResp
	OCRErr       error
	ASRResp      ai.ASRResp
	ASRErr       error
	SolveEvents  []ai.FeatureEvent
	JudgeEvents  []ai.FeatureEvent
	ReviewEvents []ai.FeatureEvent
	StreamChunks []ai.ASRChunk

	LastTurnReq  *ai.ExecuteTurnReq
	LastJudgeReq *ai.PhotoJudgeReq
}

// New 创建空配置的 ai-service 内存替身。
func New() *Fake { return &Fake{} }

// CheckHealth 返回预设健康状态。
func (f *Fake) CheckHealth(context.Context) error { return f.HealthErr }

// Close 恒成功。
func (f *Fake) Close() error { return nil }

// ExecuteTurn 记录入参并回放预设事件序列。
func (f *Fake) ExecuteTurn(
	_ context.Context,
	req ai.ExecuteTurnReq,
	onEvent func(ai.HarnessEvent) error,
) error {
	f.mu.Lock()
	copied := req
	f.LastTurnReq = &copied
	events := append([]ai.HarnessEvent(nil), f.TurnEvents...)
	retErr := f.TurnErr
	f.mu.Unlock()

	for _, ev := range events {
		if onEvent != nil {
			if err := onEvent(ev); err != nil {
				return err
			}
		}
	}
	return retErr
}

// InterpretReport 回放周报解读事件。
func (f *Fake) InterpretReport(
	_ context.Context,
	_, _ string,
	onEvent func(ai.HarnessEvent) error,
) error {
	for _, ev := range f.ReportEvents {
		if onEvent != nil {
			if err := onEvent(ev); err != nil {
				return err
			}
		}
	}
	return nil
}

// GenerateRecommendations 返回预设推荐响应。
func (f *Fake) GenerateRecommendations(context.Context, ai.RecommendReq) (ai.RecommendResp, error) {
	return f.RecResp, f.RecErr
}

// QuickReaderChat 回放阅读器快捷问答事件。
func (f *Fake) QuickReaderChat(
	_ context.Context,
	_ ai.QuickReaderReq,
	onEvent func(ai.HarnessEvent) error,
) error {
	for _, ev := range f.ReaderEvents {
		if onEvent != nil {
			if err := onEvent(ev); err != nil {
				return err
			}
		}
	}
	return nil
}

// CorrectText 返回预设纠错响应。
func (f *Fake) CorrectText(context.Context, ai.CorrectTextReq) (ai.CorrectTextResp, error) {
	return f.CorrectResp, f.CorrectErr
}

// RecognizeOCR 返回预设 OCR 响应。
func (f *Fake) RecognizeOCR(context.Context, ai.OCRReq) (ai.OCRResp, error) {
	return f.OCRResp, f.OCRErr
}

// TranscribeASR 返回预设 ASR 响应。
func (f *Fake) TranscribeASR(context.Context, ai.ASRReq) (ai.ASRResp, error) {
	return f.ASRResp, f.ASRErr
}

// OpenASRStream 返回内存流式 ASR 替身。
func (f *Fake) OpenASRStream(context.Context) (ai.ASRStreamClient, error) {
	return &fakeASRStream{chunks: append([]ai.ASRChunk(nil), f.StreamChunks...)}, nil
}

// PhotoSolve 回放拍照解题事件。
func (f *Fake) PhotoSolve(
	_ context.Context,
	_ ai.PhotoSolveReq,
	onEvent func(ai.FeatureEvent) error,
) error {
	for _, ev := range f.SolveEvents {
		if onEvent != nil {
			if err := onEvent(ev); err != nil {
				return err
			}
		}
	}
	return nil
}

// PhotoJudge 记录判题入参并回放预设事件。
func (f *Fake) PhotoJudge(
	_ context.Context,
	req ai.PhotoJudgeReq,
	onEvent func(ai.FeatureEvent) error,
) error {
	f.mu.Lock()
	copied := req
	f.LastJudgeReq = &copied
	events := append([]ai.FeatureEvent(nil), f.JudgeEvents...)
	f.mu.Unlock()

	for _, ev := range events {
		if onEvent != nil {
			if err := onEvent(ev); err != nil {
				return err
			}
		}
	}
	return nil
}

// ReciteReview 回放背诵复核事件。
func (f *Fake) ReciteReview(
	_ context.Context,
	_ ai.ReciteReviewReq,
	onEvent func(ai.FeatureEvent) error,
) error {
	for _, ev := range f.ReviewEvents {
		if onEvent != nil {
			if err := onEvent(ev); err != nil {
				return err
			}
		}
	}
	return nil
}

type fakeASRStream struct {
	chunks []ai.ASRChunk
	idx    int
}

func (s *fakeASRStream) SendStart(ai.ASRStart) error    { return nil }
func (s *fakeASRStream) SendChunk(string, []byte) error { return nil }
func (s *fakeASRStream) Finish(string) error            { return nil }
func (s *fakeASRStream) Close() error                   { return nil }
func (s *fakeASRStream) Recv() (ai.ASRChunk, error) {
	if s.idx >= len(s.chunks) {
		return ai.ASRChunk{}, io.EOF
	}
	out := s.chunks[s.idx]
	s.idx++
	return out, nil
}
