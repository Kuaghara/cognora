package config

import (
	"errors"
	"fmt"
	"os"
	"regexp"
	"strings"

	"gopkg.in/yaml.v3"
)

const (
	envConfigFile   = "APP_CONFIG_FILE"
	envAppProfile   = "APP_PROFILE"
	envJWTKey       = "JWT_SIGNING_KEY"
	envInternalKey  = "INTERNAL_AUTH_SIGNING_KEY"
	defaultYAMLPath = "config/app.yaml"
)

var envPlaceholder = regexp.MustCompile(`\$\{([A-Za-z_][A-Za-z0-9_]*)\}`)

type rawDocument struct {
	AppProfile string                 `yaml:"app_profile"`
	Profiles   map[string]profileNode `yaml:"profiles"`
	Shared     SharedConfig           `yaml:"shared"`
}

type profileNode struct {
	BusinessAPI BusinessAPIConfig `yaml:"business_api"`
}

// Load 从指定路径（或 APP_CONFIG_FILE）加载并校验全部配置与环境变量密钥。
func Load(path string) (Config, error) {
	return LoadWithEnv(path, os.LookupEnv)
}

// LoadWithEnv 使用注入的环境变量读取函数加载配置，便于单元测试隔离。
func LoadWithEnv(path string, lookup func(string) (string, bool)) (Config, error) {
	if lookup == nil {
		lookup = os.LookupEnv
	}
	resolvedPath := strings.TrimSpace(path)
	if resolvedPath == "" {
		if envPath, ok := lookup(envConfigFile); ok && strings.TrimSpace(envPath) != "" {
			resolvedPath = strings.TrimSpace(envPath)
		} else {
			resolvedPath = defaultYAMLPath
		}
	}

	raw, err := os.ReadFile(resolvedPath)
	if err != nil {
		return Config{}, fmt.Errorf("read config %q: %w", resolvedPath, err)
	}

	var doc rawDocument
	if err := yaml.Unmarshal(raw, &doc); err != nil {
		return Config{}, fmt.Errorf("parse config %q: %w", resolvedPath, err)
	}

	profile := strings.TrimSpace(doc.AppProfile)
	if envProf, ok := lookup(envAppProfile); ok && strings.TrimSpace(envProf) != "" {
		profile = strings.TrimSpace(envProf)
	}
	selected, ok := doc.Profiles[profile]
	if !ok {
		return Config{}, fmt.Errorf("unknown app profile %q", profile)
	}

	cfg := Config{
		Profile:     profile,
		BusinessAPI: selected.BusinessAPI,
		Shared:      doc.Shared,
	}
	if err := resolveEnvFields(&cfg, lookup); err != nil {
		return Config{}, err
	}
	if err := cfg.Validate(); err != nil {
		return Config{}, err
	}
	return cfg, nil
}

func resolveEnvFields(cfg *Config, lookup func(string) (string, bool)) error {
	dsnEnv := strings.TrimSpace(cfg.BusinessAPI.DatabaseDSNEnv)
	if dsnEnv == "" {
		return errors.New("business_api.database_dsn_env is required")
	}
	dsn, ok := lookup(dsnEnv)
	if !ok || strings.TrimSpace(dsn) == "" {
		return fmt.Errorf("environment variable %s is required", dsnEnv)
	}
	cfg.BusinessAPI.DatabaseDSN = strings.TrimSpace(dsn)

	if expanded, err := expandEnv(cfg.BusinessAPI.RedisURL, lookup); err == nil {
		cfg.BusinessAPI.RedisURL = expanded
	} else {
		return err
	}

	jwtKey, err := requireEnv(envJWTKey, lookup)
	if err != nil {
		return err
	}
	internalKey, err := requireEnv(envInternalKey, lookup)
	if err != nil {
		return err
	}
	cfg.Secrets.JWTSigningKey = []byte(jwtKey)
	cfg.Secrets.InternalAuthSigningKey = []byte(internalKey)

	if cfg.Shared.InternalAuth.MTLSEnabled {
		if err := expandMTLSPaths(&cfg.Shared.InternalAuth, lookup); err != nil {
			return err
		}
	}
	return nil
}

func expandMTLSPaths(auth *InternalAuthConfig, lookup func(string) (string, bool)) error {
	var err error
	if auth.CertPath, err = expandEnv(auth.CertPath, lookup); err != nil {
		return fmt.Errorf("internal_auth.cert_path: %w", err)
	}
	if auth.KeyPath, err = expandEnv(auth.KeyPath, lookup); err != nil {
		return fmt.Errorf("internal_auth.key_path: %w", err)
	}
	if auth.CACertPath, err = expandEnv(auth.CACertPath, lookup); err != nil {
		return fmt.Errorf("internal_auth.ca_cert_path: %w", err)
	}
	return nil
}

func expandEnv(val string, lookup func(string) (string, bool)) (string, error) {
	var missing string
	replaced := envPlaceholder.ReplaceAllStringFunc(val, func(match string) string {
		sub := envPlaceholder.FindStringSubmatch(match)
		if len(sub) != 2 {
			return match
		}
		envVal, ok := lookup(sub[1])
		if !ok || strings.TrimSpace(envVal) == "" {
			if missing == "" {
				missing = sub[1]
			}
			return ""
		}
		return strings.TrimSpace(envVal)
	})
	if missing != "" {
		return "", fmt.Errorf("environment variable %s is not set", missing)
	}
	return strings.TrimSpace(replaced), nil
}

func requireEnv(name string, lookup func(string) (string, bool)) (string, error) {
	val, ok := lookup(name)
	if !ok || strings.TrimSpace(val) == "" {
		return "", fmt.Errorf("environment variable %s is required", name)
	}
	return strings.TrimSpace(val), nil
}

// Validate 在启动期一次性校验端口、密钥长度、gRPC 12 MB 上限与 6 类 Redis TTL。
func (c Config) Validate() error {
	if err := c.validateCore(); err != nil {
		return err
	}
	if err := c.validateRedis(); err != nil {
		return err
	}
	return c.validateShared()
}

func (c Config) validateCore() error {
	if strings.TrimSpace(c.BusinessAPI.HTTPAddr) == "" {
		return errors.New("business_api.http_addr is required")
	}
	if strings.TrimSpace(c.BusinessAPI.GRPCAddr) == "" {
		return errors.New("business_api.grpc_addr is required")
	}
	if strings.TrimSpace(c.BusinessAPI.AIServiceGRPCURL) == "" {
		return errors.New("business_api.ai_service_grpc_url is required")
	}
	if strings.TrimSpace(c.BusinessAPI.DatabaseDSN) == "" {
		return errors.New("database DSN is required")
	}
	if strings.TrimSpace(c.BusinessAPI.RedisURL) == "" {
		return errors.New("business_api.redis_url is required")
	}
	if len(c.Secrets.JWTSigningKey) < MinSigningKeyBytes {
		return fmt.Errorf("JWT_SIGNING_KEY must be at least %d bytes", MinSigningKeyBytes)
	}
	if len(c.Secrets.InternalAuthSigningKey) < MinSigningKeyBytes {
		return fmt.Errorf("INTERNAL_AUTH_SIGNING_KEY must be at least %d bytes", MinSigningKeyBytes)
	}
	if c.BusinessAPI.HTTP.ReadHeaderTimeout.Std() <= 0 || c.BusinessAPI.HTTP.IdleTimeout.Std() <= 0 {
		return errors.New("business_api.http timeouts must be positive")
	}
	return nil
}

func (c Config) validateRedis() error {
	r := c.BusinessAPI.Redis
	if strings.TrimSpace(r.KeyPrefix) == "" {
		return errors.New("business_api.redis.key_prefix is required")
	}
	if r.ConversationContextTTL.Std() <= 0 ||
		r.PhotoReferenceTTL.Std() <= 0 ||
		r.WSTicketTTL.Std() <= 0 ||
		r.UserSpaceTTL.Std() <= 0 ||
		r.DedupTTL.Std() <= 0 {
		return errors.New("all business_api.redis TTLs must be positive")
	}
	rl := r.RateLimit
	if rl.MinuteWindow.Std() <= 0 || rl.DayWindow.Std() <= 0 ||
		rl.AIPerMinute <= 0 || rl.OCRPerMinute <= 0 || rl.ASRPerMinute <= 0 || rl.AIPerDay <= 0 {
		return errors.New("business_api.redis.rate_limit settings must be positive")
	}
	return nil
}

func (c Config) validateShared() error {
	if c.Shared.GRPC.MaxRecvMsgBytes < DefaultGRPCMaxBytes ||
		c.Shared.GRPC.MaxSendMsgBytes < DefaultGRPCMaxBytes {
		return fmt.Errorf("shared.grpc message size caps must be at least %d bytes", DefaultGRPCMaxBytes)
	}
	if c.Shared.Auth.AccessTokenTTL.Std() <= 0 || c.Shared.Auth.RefreshTokenTTL.Std() <= 0 {
		return errors.New("shared.auth token TTLs must be positive")
	}
	ia := c.Shared.InternalAuth
	if ia.DelegatedTokenTTL.Std() <= 0 || ia.ClockSkew.Std() < 0 {
		return errors.New("shared.internal_auth TTL/clock_skew invalid")
	}
	if ia.MTLSEnabled && (ia.CertPath == "" || ia.KeyPath == "" || ia.CACertPath == "") {
		return errors.New("mTLS cert/key/ca paths are required when mtls_enabled is true")
	}
	rs := c.Shared.Assistant.RunStream
	if rs.MaxBufferBytes <= 0 || rs.MaxConcurrentRuns <= 0 || rs.SSEWriteTimeout.Std() <= 0 {
		return errors.New("shared.assistant.run_stream limits must be positive")
	}
	return nil
}
