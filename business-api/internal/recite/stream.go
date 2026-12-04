package recite

import (
	"context"
	"errors"
	"io"
	"strings"
	"sync"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/ai"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

// ConsumeWSTicket 通过 Redis 原子 GETDEL 消费一次性背诵 WebSocket 票据，二次使用必然失败（4012）。
func (s *Service) ConsumeWSTicket(
	ctx context.Context,
	rawTicket, resourceID string,
) (WSTicketInfo, error) {
	if s.tickets == nil {
		return WSTicketInfo{}, ErrWSTicketInvalid
	}
	tok := strings.TrimSpace(rawTicket)
	resID := strings.TrimSpace(resourceID)
	if tok == "" || len(resID) != 26 {
		return WSTicketInfo{}, ErrWSTicketInvalid
	}
	consumed, err := s.tickets.ConsumeWSTicket(ctx, cognorautil.SHA256Hex(tok))
	if err != nil {
		return WSTicketInfo{}, ErrWSTicketInvalid
	}
	if !strings.EqualFold(consumed.Purpose, WSPurposeRecite) {
		return WSTicketInfo{}, ErrWSTicketInvalid
	}
	if consumed.ResourceID != "" && consumed.ResourceID != resID {
		return WSTicketInfo{}, ErrWSTicketInvalid
	}
	stored, err := s.repo.GetSession(ctx, consumed.UserID, consumed.SpaceID, resID)
	if err != nil {
		return WSTicketInfo{}, ErrWSTicketInvalid
	}
	if stored.Session.Status != StatusActive || !s.clock.Now().UTC().Before(stored.Session.ExpiresAt) {
		return WSTicketInfo{}, ErrWSTicketInvalid
	}
	return WSTicketInfo{
		UserID:     consumed.UserID,
		SpaceID:    consumed.SpaceID,
		ResourceID: resID,
	}, nil
}

type recvState struct {
	mu       sync.Mutex
	lastText string
	lastConf float64
	err      error
}

// StreamAudio 将 WS 音频分片流式推送至 ai.TranscribeAsrStream（含 10MB/120s 保护与 CloseSend），
// 并在识别结束后自动将转写文本写入对应背诵检查会话。
func (s *Service) StreamAudio(
	ctx context.Context,
	ticket WSTicketInfo,
	meta ASRStreamMeta,
	chunks <-chan []byte,
	onPartial func(ASRPartial) error,
) (ASRResult, error) {
	if s.ai == nil {
		return ASRResult{}, ErrInvalidASR
	}
	if ticket.UserID == "" || ticket.SpaceID == "" || len(ticket.ResourceID) != 26 {
		return ASRResult{}, ErrWSTicketInvalid
	}
	start := buildASRStart(meta)
	callCtx := ai.WithCallAuth(ctx, ai.CallAuth{UserID: ticket.UserID, SpaceID: ticket.SpaceID})
	stream, err := s.ai.OpenASRStream(callCtx)
	if err != nil {
		return ASRResult{}, err
	}
	defer func() { _ = stream.Close() }()

	if err := stream.SendStart(start); err != nil {
		return ASRResult{}, err
	}

	state := &recvState{lastConf: 1.0}
	tg := cognorautil.NewTaskGroup(s.logger)
	tg.Go(callCtx, "recite-asr-recv", func(_ context.Context) {
		consumeASRStream(stream, state, onPartial)
	})

	startAt := s.clock.Now()
	totalBytes, sendErr := forwardAudioChunks(callCtx, stream, start.RequestID, chunks, s.clock, startAt)
	if sendErr != nil || totalBytes == 0 {
		_ = stream.Close()
		tg.Wait()
		if sendErr != nil {
			return ASRResult{}, sendErr
		}
		return ASRResult{}, ErrInvalidASR
	}
	// 发送完毕必须调用 Finish（内部发送 finish 帧并执行 CloseSend）；失败时须先 Close 再 Wait 防死锁。
	if err := stream.Finish(start.RequestID); err != nil {
		_ = stream.Close()
		tg.Wait()
		return ASRResult{}, err
	}
	tg.Wait()

	asr, err := extractFinalASR(state)
	if err != nil {
		return ASRResult{}, err
	}
	if err := s.repo.SaveTranscript(
		ctx, ticket.UserID, ticket.SpaceID, ticket.ResourceID, asr, s.clock.Now().UTC(),
	); err != nil {
		return ASRResult{}, err
	}
	return asr, nil
}

func buildASRStart(meta ASRStreamMeta) ai.ASRStart {
	reqID := strings.TrimSpace(meta.RequestID)
	if reqID == "" {
		reqID = cognorautil.NewPrefixedID("req")
	}
	mime := strings.TrimSpace(meta.MimeType)
	if mime == "" {
		mime = "audio/wav"
	}
	lang := strings.TrimSpace(meta.Language)
	if lang == "" {
		lang = "auto"
	}
	return ai.ASRStart{
		RequestID:    reqID,
		MimeType:     mime,
		Language:     lang,
		SampleRateHz: meta.SampleRateHz,
		Channels:     meta.Channels,
	}
}

func consumeASRStream(
	stream ai.ASRStreamClient,
	state *recvState,
	onPartial func(ASRPartial) error,
) {
	for {
		ch, err := stream.Recv()
		if errors.Is(err, io.EOF) {
			return
		}
		if err != nil {
			state.mu.Lock()
			state.err = err
			state.mu.Unlock()
			return
		}
		conf := 1.0
		if ch.Confidence != nil {
			conf = *ch.Confidence
		}
		if strings.TrimSpace(ch.Text) != "" {
			state.mu.Lock()
			state.lastText = ch.Text
			state.lastConf = conf
			state.mu.Unlock()
		}
		if onPartial != nil {
			if cbErr := onPartial(ASRPartial{
				Sequence:   ch.Sequence,
				Text:       ch.Text,
				Confidence: conf,
				IsFinal:    ch.IsFinal,
			}); cbErr != nil {
				state.mu.Lock()
				state.err = cbErr
				state.mu.Unlock()
				return
			}
		}
	}
}

func extractFinalASR(state *recvState) (ASRResult, error) {
	state.mu.Lock()
	text, conf, rErr := strings.TrimSpace(state.lastText), state.lastConf, state.err
	state.mu.Unlock()
	if rErr != nil {
		return ASRResult{}, rErr
	}
	asr := ASRResult{
		Text:               text,
		Confidence:         clampConf(conf),
		LowConfidenceWords: []string{},
	}
	if err := validateASR(asr); err != nil {
		return ASRResult{}, err
	}
	return asr, nil
}

func forwardAudioChunks(
	ctx context.Context,
	stream ai.ASRStreamClient,
	reqID string,
	chunks <-chan []byte,
	clk cognorautil.Clock,
	startAt time.Time,
) (int, error) {
	total := 0
	for {
		select {
		case <-ctx.Done():
			return total, ctx.Err()
		case buf, ok := <-chunks:
			if !ok {
				return total, nil
			}
			if len(buf) == 0 {
				continue
			}
			total += len(buf)
			if total > MaxAudioBytes || clk.Now().Sub(startAt) > MaxAudioDuration {
				return total, ErrAudioTooLarge
			}
			if err := stream.SendChunk(reqID, buf); err != nil {
				return total, err
			}
		}
	}
}

func clampConf(v float64) float64 {
	if v < 0 {
		return 0
	}
	if v > 1 {
		return 1
	}
	return v
}
