package httptransport

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
	"github.com/Kuaghara/cognora/business-api/internal/recite"
)

type reciteWSMsg struct {
	Type            string  `json:"type"`
	Data            string  `json:"data,omitempty"`
	MimeType        string  `json:"mimeType,omitempty"`
	Language        string  `json:"language,omitempty"`
	SampleRateHz    *int32  `json:"sampleRateHz,omitempty"`
	Channels        *int32  `json:"channels,omitempty"`
	Text            string  `json:"text,omitempty"`
	Confidence      float64 `json:"confidence,omitempty"`
	ReciteSessionID string  `json:"reciteSessionId,omitempty"`
	ErrorCode       string  `json:"errorCode,omitempty"`
	Message         string  `json:"message,omitempty"`
}

func (e *routeEnv) handleReciteWS(c *Context) error {
	tok := extractBearer(c.Header(headerAuth))
	if tok == "" {
		tok = strings.TrimSpace(c.Query("ticket"))
	}
	resID := strings.TrimSpace(c.Header("X-WS-Resource-ID"))
	if resID == "" {
		resID = strings.TrimSpace(c.Query("resourceId"))
	}
	ticket, err := e.deps.Recite.ConsumeWSTicket(c.Ctx(), tok, resID)
	if err != nil {
		return err
	}
	if err := e.allowASR(c.Ctx(), ticket.UserID); err != nil {
		return err
	}
	conn, err := UpgradeWS(c.Writer(), c.Request(), e.deps.WSConfig)
	if err != nil {
		return nil
	}
	defer func() { _ = conn.Close() }()

	e.serveReciteWS(c.Ctx(), conn, c.RequestID(), ticket)
	return nil
}

type wsSender struct {
	mu           sync.Mutex
	conn         *websocket.Conn
	writeTimeout time.Duration
}

func (s *wsSender) sendJSON(msg reciteWSMsg) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	_ = s.conn.SetWriteDeadline(time.Now().Add(s.writeTimeout))
	return s.conn.WriteJSON(msg)
}

func (s *wsSender) sendPing() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.conn.WriteControl(websocket.PingMessage, nil, time.Now().Add(s.writeTimeout))
}

func (e *routeEnv) serveReciteWS(
	ctx context.Context,
	conn *websocket.Conn,
	reqID string,
	ticket recite.WSTicketInfo,
) {
	wTimeout := e.deps.WSConfig.WriteTimeout
	if wTimeout <= 0 {
		wTimeout = defaultWSWriteTimeout
	}
	pingEvery := e.deps.WSConfig.PingInterval
	if pingEvery <= 0 {
		pingEvery = defaultWSPingInterval
	}
	sender := &wsSender{conn: conn, writeTimeout: wTimeout}
	_ = sender.sendJSON(reciteWSMsg{
		Type:            "ready",
		ReciteSessionID: ticket.ResourceID,
	})

	wsCtx, cancel := context.WithCancel(ctx)
	defer cancel()

	tg := cognorautil.NewTaskGroup(e.logger)
	tg.Go(wsCtx, "recite-ws-ping", func(pCtx context.Context) {
		ticker := time.NewTicker(pingEvery)
		defer ticker.Stop()
		for {
			select {
			case <-pCtx.Done():
				return
			case <-ticker.C:
				if err := sender.sendPing(); err != nil {
					cancel()
					return
				}
			}
		}
	})

	chunks := make(chan []byte, 32)
	meta := recite.ASRStreamMeta{RequestID: reqID, MimeType: "audio/wav", Language: "auto"}
	var (
		started   bool
		streamRes recite.ASRResult
		streamErr error
		streamTG  = cognorautil.NewTaskGroup(e.logger)
	)
	ensureStart := func() {
		if started {
			return
		}
		started = true
		metaCopy := meta
		streamTG.Go(wsCtx, "recite-ws-asr", func(sCtx context.Context) {
			streamRes, streamErr = e.deps.Recite.StreamAudio(
				sCtx, ticket, metaCopy, chunks,
				func(p recite.ASRPartial) error {
					return sender.sendJSON(reciteWSMsg{
						Type:            "partial",
						Text:            p.Text,
						Confidence:      p.Confidence,
						ReciteSessionID: ticket.ResourceID,
					})
				},
			)
			// StreamAudio 提前失败时立即取消上下文并打断读阻塞，防止 chunks 满载死锁。
			if streamErr != nil {
				cancel()
				_ = conn.SetReadDeadline(time.Now())
			}
		})
	}

	readErr := readWSFrames(wsCtx, conn, &meta, &started, chunks, ensureStart)
	close(chunks)
	streamTG.Wait()
	cancel()
	tg.Wait()

	if streamErr != nil {
		sendWSErr(sender, streamErr)
		return
	}
	if readErr != nil {
		sendWSErr(sender, readErr)
		return
	}
	_ = sender.sendJSON(reciteWSMsg{
		Type:            "finished",
		Text:            streamRes.Text,
		Confidence:      streamRes.Confidence,
		ReciteSessionID: ticket.ResourceID,
	})
}

func readWSFrames(
	ctx context.Context,
	conn *websocket.Conn,
	meta *recite.ASRStreamMeta,
	started *bool,
	chunks chan<- []byte,
	ensureStart func(),
) error {
	for {
		msgType, data, err := conn.ReadMessage()
		if err != nil {
			if websocket.IsCloseError(err, websocket.CloseNormalClosure, websocket.CloseGoingAway) {
				return nil
			}
			return err
		}
		if msgType == websocket.BinaryMessage {
			ensureStart()
			if err := pushChunk(ctx, chunks, data); err != nil {
				return err
			}
			continue
		}
		var msg reciteWSMsg
		if err := json.Unmarshal(data, &msg); err != nil {
			return apperr.Invalid("WebSocket 消息格式不合法")
		}
		switch strings.ToLower(strings.TrimSpace(msg.Type)) {
		case "start":
			if !*started {
				if v := strings.TrimSpace(msg.MimeType); v != "" {
					meta.MimeType = v
				}
				if v := strings.TrimSpace(msg.Language); v != "" {
					meta.Language = v
				}
				meta.SampleRateHz = msg.SampleRateHz
				meta.Channels = msg.Channels
				ensureStart()
			}
		case "audio":
			raw, err := base64.StdEncoding.DecodeString(msg.Data)
			if err != nil || len(raw) == 0 {
				return apperr.Invalid("音频分片 Base64 编码不合法")
			}
			ensureStart()
			if err := pushChunk(ctx, chunks, raw); err != nil {
				return err
			}
		case "finish":
			ensureStart()
			return nil
		case "pong":
			continue
		}
	}
}

func pushChunk(ctx context.Context, ch chan<- []byte, data []byte) error {
	select {
	case <-ctx.Done():
		return ctx.Err()
	case ch <- data:
		return nil
	}
}

func (s *wsSender) sendClose() {
	s.mu.Lock()
	defer s.mu.Unlock()
	_ = s.conn.WriteControl(
		websocket.CloseMessage,
		websocket.FormatCloseMessage(websocket.CloseNormalClosure, ""),
		time.Now().Add(s.writeTimeout),
	)
}

func sendWSErr(sender *wsSender, err error) {
	code := "5000"
	msg := apperr.ErrInternal.Message
	var bizErr *apperr.Error
	if errors.As(err, &bizErr) {
		code = stringInt(bizErr.Code)
		msg = bizErr.Message
	}
	_ = sender.sendJSON(reciteWSMsg{Type: "error", ErrorCode: code, Message: msg})
	sender.sendClose()
}

func stringInt(n int) string {
	b, _ := json.Marshal(n)
	return string(b)
}

func extractBearer(raw string) string {
	parts := strings.Fields(strings.TrimSpace(raw))
	if len(parts) == 2 && strings.EqualFold(parts[0], "Bearer") {
		return parts[1]
	}
	return ""
}
