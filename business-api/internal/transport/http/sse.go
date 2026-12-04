package httptransport

import (
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

const defaultSSEWriteTimeout = 10 * time.Second

// SSEWriter 按标准帧格式输出 SSE，并通过 ResponseController 为单次写帧施加 10s 死线。
type SSEWriter struct {
	w            http.ResponseWriter
	rc           *http.ResponseController
	writeTimeout time.Duration
	requestID    string
	clock        cognorautil.Clock
}

// NewSSEWriter 初始化 SSE 响应头并立即刷新，开始推流后禁止再写 HTTP 错误响应。
func NewSSEWriter(w http.ResponseWriter, reqID string, writeTimeout time.Duration) *SSEWriter {
	if writeTimeout <= 0 {
		writeTimeout = defaultSSEWriteTimeout
	}
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.Header().Set("X-Accel-Buffering", "no")
	w.WriteHeader(http.StatusOK)

	rc := http.NewResponseController(w)
	_ = rc.Flush()
	return &SSEWriter{
		w:            w,
		rc:           rc,
		writeTimeout: writeTimeout,
		requestID:    reqID,
		clock:        cognorautil.RealClock{},
	}
}

// WriteEvent 输出单帧标准 SSE（id: <seq> / event: <type> / data: <json>）并立即 Flush。
func (s *SSEWriter) WriteEvent(seq int64, event string, payload any) error {
	raw, err := json.Marshal(payload)
	if err != nil {
		return fmt.Errorf("marshal sse payload: %w", err)
	}
	safeEvent := flattenLine(event)
	safeData := flattenLine(string(raw))

	// 单次写帧设 10s 写死线，写完后立即清除，避免空闲间隔触发响应收尾超时。
	_ = s.rc.SetWriteDeadline(time.Now().Add(s.writeTimeout))
	defer func() { _ = s.rc.SetWriteDeadline(time.Time{}) }()
	if _, err := fmt.Fprintf(s.w, "id: %d\nevent: %s\ndata: %s\n\n", seq, safeEvent, safeData); err != nil {
		return fmt.Errorf("write sse frame: %w", err)
	}
	return s.rc.Flush()
}

// WriteHeartbeat 发送不进入 AI 上下文的标准心跳帧。
func (s *SSEWriter) WriteHeartbeat(seq int64) error {
	return s.WriteEvent(seq, "heartbeat", map[string]any{
		"event":     "heartbeat",
		"requestId": s.requestID,
		"seq":       seq,
		"timestamp": s.clock.Now().UTC().Format(time.RFC3339),
	})
}

func flattenLine(val string) string {
	val = strings.ReplaceAll(val, "\r", " ")
	return strings.ReplaceAll(val, "\n", " ")
}
