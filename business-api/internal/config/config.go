package config

import "time"

const (
	// MinSigningKeyBytes 规定 JWT 与内部委托签名密钥的最小字节长度。
	MinSigningKeyBytes = 32
	// DefaultGRPCMaxBytes 对齐双端显式 12 MB 消息体上限。
	DefaultGRPCMaxBytes = 12 << 20
)

// Config 为 business-api 校验通过后的强类型运行时配置。
type Config struct {
	Profile     string
	BusinessAPI BusinessAPIConfig
	Shared      SharedConfig
	Secrets     SecretsConfig
}

// BusinessAPIConfig 包含 Go 服务监听地址、MySQL/Redis 依赖与超时设置。
type BusinessAPIConfig struct {
	HTTPAddr         string          `yaml:"http_addr"`
	GRPCAddr         string          `yaml:"grpc_addr"`
	AIServiceGRPCURL string          `yaml:"ai_service_grpc_url"`
	DatabaseDSNEnv   string          `yaml:"database_dsn_env"`
	DatabaseDSN      string          `yaml:"-"`
	RedisURL         string          `yaml:"redis_url"`
	Redis            RedisConfig     `yaml:"redis"`
	HTTP             HTTPConfig      `yaml:"http"`
	InternalAuth     PeerAuthConfig  `yaml:"internal_auth"`
	Heartbeat        HeartbeatConfig `yaml:"heartbeat"`
}

// RedisConfig 包含 Go 专属持久化 Redis 的前缀及 6 类 TTL/限流配置。
type RedisConfig struct {
	KeyPrefix              string          `yaml:"key_prefix"`
	ConversationContextTTL Duration        `yaml:"conversation_context_ttl"`
	PhotoReferenceTTL      Duration        `yaml:"photo_reference_ttl"`
	WSTicketTTL            Duration        `yaml:"ws_ticket_ttl"`
	UserSpaceTTL           Duration        `yaml:"user_space_ttl"`
	RateLimit              RateLimitConfig `yaml:"rate_limit"`
	DedupTTL               Duration        `yaml:"dedup_ttl"`
}

// RateLimitConfig 控制 AI / OCR / ASR 成本限流窗口与阈值。
type RateLimitConfig struct {
	MinuteWindow Duration `yaml:"minute_window"`
	DayWindow    Duration `yaml:"day_window"`
	AIPerMinute  int      `yaml:"ai_per_minute"`
	OCRPerMinute int      `yaml:"ocr_per_minute"`
	ASRPerMinute int      `yaml:"asr_per_minute"`
	AIPerDay     int      `yaml:"ai_per_day"`
}

// HTTPConfig 控制 HTTP 服务头超时与空闲连接超时（禁设全局短 WriteTimeout）。
type HTTPConfig struct {
	ReadHeaderTimeout Duration `yaml:"read_header_timeout"`
	IdleTimeout       Duration `yaml:"idle_timeout"`
}

// PeerAuthConfig 描述内部双向 mTLS 与委托令牌对端身份。
type PeerAuthConfig struct {
	Identity       string `yaml:"identity"`
	PeerIdentity   string `yaml:"peer_identity"`
	PeerServerName string `yaml:"peer_server_name"`
}

// HeartbeatConfig 控制 SSE 与 WebSocket 保活周期。
type HeartbeatConfig struct {
	WebSocketPingInterval Duration `yaml:"websocket_ping_interval"`
	WebSocketPongTimeout  Duration `yaml:"websocket_pong_timeout"`
	SSEInterval           Duration `yaml:"sse_interval"`
	ClientTimeout         Duration `yaml:"client_timeout"`
}

// SharedConfig 映射 app.yaml 的 shared 区块。
type SharedConfig struct {
	RequestTimeout    Duration           `yaml:"request_timeout"`
	StreamIdleTimeout Duration           `yaml:"stream_idle_timeout"`
	RateLimitRPS      int                `yaml:"rate_limit_rps"`
	GRPC              GRPCConfig         `yaml:"grpc"`
	Auth              AuthConfig         `yaml:"auth"`
	InternalAuth      InternalAuthConfig `yaml:"internal_auth"`
	PendingActions    PendingConfig      `yaml:"pending_actions"`
	Assistant         AssistantConfig    `yaml:"assistant"`
}

// GRPCConfig 控制双端显式 12 MB 收发上限。
type GRPCConfig struct {
	MaxRecvMsgBytes int `yaml:"max_recv_msg_bytes"`
	MaxSendMsgBytes int `yaml:"max_send_msg_bytes"`
}

// AuthConfig 控制用户访问令牌、刷新令牌与 WS 票据策略。
type AuthConfig struct {
	AccessTokenTTL         Duration `yaml:"access_token_ttl"`
	RefreshTokenTTL        Duration `yaml:"refresh_token_ttl"`
	WebSocketTicketTTL     Duration `yaml:"websocket_ticket_ttl"`
	WebSocketTicketMaxUses int      `yaml:"websocket_ticket_max_uses"`
	RateLimitRPS           int      `yaml:"rate_limit_rps"`
}

// InternalAuthConfig 控制 mTLS 证书路径、委托 JWT 有效期与时钟偏移容忍。
type InternalAuthConfig struct {
	MTLSEnabled       bool     `yaml:"mtls_enabled"`
	DelegatedTokenTTL Duration `yaml:"delegated_token_ttl"`
	ClockSkew         Duration `yaml:"clock_skew"`
	CertPath          string   `yaml:"cert_path"`
	KeyPath           string   `yaml:"key_path"`
	CACertPath        string   `yaml:"ca_cert_path"`
}

// PendingConfig 控制高风险审批动作默认有效期。
type PendingConfig struct {
	TTL Duration `yaml:"ttl"`
}

// AssistantConfig 控制助学团等待超时与 RunStream 内存上限。
type AssistantConfig struct {
	WaitingInputTTL     Duration        `yaml:"waiting_input_ttl"`
	WaitingApprovalTTL  Duration        `yaml:"waiting_approval_ttl"`
	TransitionRetention Duration        `yaml:"transition_retention"`
	RunStream           RunStreamConfig `yaml:"run_stream"`
}

// RunStreamConfig 控制连接解耦流式缓冲的三道内存硬上限。
type RunStreamConfig struct {
	MergeInterval     Duration `yaml:"merge_interval"`
	MaxBufferBytes    int      `yaml:"max_buffer_bytes"`
	MaxConcurrentRuns int      `yaml:"max_concurrent_runs"`
	RetainedRunsMax   int      `yaml:"retained_runs_max"`
	RetainedTTL       Duration `yaml:"retained_ttl"`
	SSEWriteTimeout   Duration `yaml:"sse_write_timeout"`
	RunMaxDuration    Duration `yaml:"run_max_duration"`
	DBCommitTimeout   Duration `yaml:"db_commit_timeout"`
}

// SecretsConfig 保存启动期已校验长度的运行时密钥。
type SecretsConfig struct {
	JWTSigningKey          []byte
	InternalAuthSigningKey []byte
}

// RequestTimeoutStd 返回标准库类型的普通请求超时。
func (c Config) RequestTimeoutStd() time.Duration { return c.Shared.RequestTimeout.Std() }
