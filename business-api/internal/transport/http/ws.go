package httptransport

import (
	"net/http"
	"time"

	"github.com/gorilla/websocket"

	"github.com/Kuaghara/cognora/business-api/internal/config"
)

const (
	defaultWSReadLimit    int64 = 10 << 20
	defaultWSWriteTimeout       = 10 * time.Second
	defaultWSPingInterval       = 25 * time.Second
	defaultWSPongTimeout        = 45 * time.Second
)

// WSConfig 控制背诵流式 WebSocket 升级与保活参数。
type WSConfig struct {
	ReadLimitBytes int64
	PingInterval   time.Duration
	PongTimeout    time.Duration
	WriteTimeout   time.Duration
	CheckOrigin    func(*http.Request) bool
}

// DefaultWSConfig 从 app.yaml 心跳配置派生默认 WebSocket 参数。
func DefaultWSConfig(hb config.HeartbeatConfig) WSConfig {
	ping := hb.WebSocketPingInterval.Std()
	if ping <= 0 {
		ping = defaultWSPingInterval
	}
	pong := hb.WebSocketPongTimeout.Std()
	if pong <= 0 {
		pong = defaultWSPongTimeout
	}
	return WSConfig{
		ReadLimitBytes: defaultWSReadLimit,
		PingInterval:   ping,
		PongTimeout:    pong,
		WriteTimeout:   defaultWSWriteTimeout,
	}
}

// UpgradeWS 将认证通过的 HTTP 连接升级为 WebSocket 并配置单消息上限与 Pong 续期。
func UpgradeWS(w http.ResponseWriter, r *http.Request, cfg WSConfig) (*websocket.Conn, error) {
	readLimit := cfg.ReadLimitBytes
	if readLimit <= 0 {
		readLimit = defaultWSReadLimit
	}
	pongTimeout := cfg.PongTimeout
	if pongTimeout <= 0 {
		pongTimeout = defaultWSPongTimeout
	}
	upgrader := websocket.Upgrader{
		ReadBufferSize:  4096,
		WriteBufferSize: 4096,
		CheckOrigin:     cfg.CheckOrigin,
	}
	conn, err := upgrader.Upgrade(w, r, nil)
	if err != nil {
		return nil, err
	}
	conn.SetReadLimit(readLimit)
	_ = conn.SetReadDeadline(time.Now().Add(pongTimeout))
	conn.SetPongHandler(func(string) error {
		return conn.SetReadDeadline(time.Now().Add(pongTimeout))
	})
	return conn, nil
}
