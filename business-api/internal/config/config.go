package config

import (
	"errors"
	"fmt"
	"net"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"

	"gopkg.in/yaml.v3"
)

const (
	envProfile    = "APP_PROFILE"
	envConfigFile = "APP_CONFIG_FILE"
)

var (
	envNamePattern     = regexp.MustCompile(`^[A-Za-z_][A-Za-z0-9_]*$`)
	profileNamePattern = regexp.MustCompile(`^[A-Za-z0-9_-]+$`)
)

// Options controls configuration discovery. Zero values use process defaults.
type Options struct {
	Path       string
	Profile    string
	WorkingDir string
	LookupEnv  func(string) (string, bool)
}

// Config contains only the settings owned by business-api.
type Config struct {
	Profile     string
	SourcePath  string
	BusinessAPI BusinessAPIConfig
	Shared      SharedConfig
}

// BusinessAPIConfig contains the business-api profile settings.
type BusinessAPIConfig struct {
	HTTPAddr         string                    `yaml:"http_addr"`
	GRPCAddr         string                    `yaml:"grpc_addr"`
	AIServiceGRPCURL string                    `yaml:"ai_service_grpc_url"`
	DatabaseDSNEnv   string                    `yaml:"database_dsn_env"`
	InternalAuth     ServiceMTLSIdentityConfig `yaml:"internal_auth"`
	Heartbeat        HeartbeatConfig           `yaml:"heartbeat"`
}

// ServiceMTLSIdentityConfig binds this service to its own certificate and
// the one peer certificate it is allowed to trust.
type ServiceMTLSIdentityConfig struct {
	Identity       string `yaml:"identity"`
	PeerIdentity   string `yaml:"peer_identity"`
	PeerServerName string `yaml:"peer_server_name"`
}

// HeartbeatConfig contains transport heartbeat settings.
type HeartbeatConfig struct {
	WebSocketPingInterval Duration `yaml:"websocket_ping_interval"`
	WebSocketPongTimeout  Duration `yaml:"websocket_pong_timeout"`
	SSEInterval           Duration `yaml:"sse_interval"`
	ClientTimeout         Duration `yaml:"client_timeout"`
}

// SharedConfig is the shared runtime subset needed by business-api.
type SharedConfig struct {
	RequestTimeout    Duration             `yaml:"request_timeout"`
	StreamIdleTimeout Duration             `yaml:"stream_idle_timeout"`
	RateLimitRPS      int                  `yaml:"rate_limit_rps"`
	Auth              AuthConfig           `yaml:"auth"`
	InternalAuth      InternalAuthConfig   `yaml:"internal_auth"`
	PendingActions    PendingActionsConfig `yaml:"pending_actions"`
	Assistant         AssistantConfig      `yaml:"assistant"`
}

// AuthConfig contains token lifetimes used by the business API.
type AuthConfig struct {
	AccessTokenTTL         Duration `yaml:"access_token_ttl"`
	RefreshTokenTTL        Duration `yaml:"refresh_token_ttl"`
	WebSocketTicketTTL     Duration `yaml:"websocket_ticket_ttl"`
	WebSocketTicketMaxUses int      `yaml:"websocket_ticket_max_uses"`
	RateLimitRPS           int      `yaml:"rate_limit_rps"`
}

// PendingActionsConfig controls the lifetime of a server-side frozen action.
type PendingActionsConfig struct {
	TTL Duration `yaml:"ttl"`
}

// AssistantConfig controls resumable Assistant checkpoint retention.
type AssistantConfig struct {
	WaitingInputTTL     Duration `yaml:"waiting_input_ttl"`
	WaitingApprovalTTL  Duration `yaml:"waiting_approval_ttl"`
	TransitionRetention Duration `yaml:"transition_retention"`
}

// InternalAuthConfig contains service-to-service capability lifetimes.
type InternalAuthConfig struct {
	MTLSEnabled   bool     `yaml:"mtls_enabled"`
	RunLeaseTTL   Duration `yaml:"run_lease_ttl"`
	ClockSkew     Duration `yaml:"clock_skew"`
	CertPathEnv   string   `yaml:"cert_path"`
	KeyPathEnv    string   `yaml:"key_path"`
	CACertPathEnv string   `yaml:"ca_cert_path"`
}

type document struct {
	AppProfile string                     `yaml:"app_profile"`
	Profiles   map[string]profileDocument `yaml:"profiles"`
	Shared     SharedConfig               `yaml:"shared"`
}

type profileDocument struct {
	BusinessAPI BusinessAPIConfig `yaml:"business_api"`
}

// Load reads the selected profile from config/app.yaml and validates it.
func Load(opts Options) (Config, error) {
	lookupEnv := opts.LookupEnv
	if lookupEnv == nil {
		lookupEnv = os.LookupEnv
	}

	path, err := resolveConfigPath(opts, lookupEnv)
	if err != nil {
		return Config{}, err
	}

	content, err := os.ReadFile(path)
	if err != nil {
		return Config{}, fmt.Errorf("read config %q: %w", path, err)
	}

	var doc document
	if err := yaml.Unmarshal(content, &doc); err != nil {
		return Config{}, fmt.Errorf("parse config %q: %w", path, err)
	}

	profile := strings.TrimSpace(opts.Profile)
	if profile == "" {
		profile = strings.TrimSpace(envValue(lookupEnv, envProfile))
	}
	if profile == "" {
		profile = strings.TrimSpace(doc.AppProfile)
	}
	if profile == "" {
		return Config{}, errors.New("config profile is empty; set app_profile or APP_PROFILE")
	}
	if !profileNamePattern.MatchString(profile) {
		return Config{}, fmt.Errorf("invalid config profile %q", profile)
	}

	selected, ok := doc.Profiles[profile]
	if !ok {
		return Config{}, fmt.Errorf("config profile %q does not exist", profile)
	}

	cfg := Config{
		Profile:     profile,
		SourcePath:  path,
		BusinessAPI: selected.BusinessAPI,
		Shared:      doc.Shared,
	}
	if err := validate(cfg); err != nil {
		return Config{}, fmt.Errorf("validate config profile %q: %w", profile, err)
	}

	return cfg, nil
}

func resolveConfigPath(opts Options, lookupEnv func(string) (string, bool)) (string, error) {
	if path := strings.TrimSpace(opts.Path); path != "" {
		return filepath.Abs(path)
	}
	if path := strings.TrimSpace(envValue(lookupEnv, envConfigFile)); path != "" {
		return filepath.Abs(path)
	}

	workingDir := strings.TrimSpace(opts.WorkingDir)
	if workingDir == "" {
		var err error
		workingDir, err = os.Getwd()
		if err != nil {
			return "", fmt.Errorf("get working directory: %w", err)
		}
	}

	return discoverConfigPath(workingDir)
}

func discoverConfigPath(start string) (string, error) {
	current, err := filepath.Abs(start)
	if err != nil {
		return "", fmt.Errorf("resolve config search directory: %w", err)
	}

	for {
		candidate := filepath.Join(current, "config", "app.yaml")
		info, statErr := os.Stat(candidate)
		if statErr == nil && info.Mode().IsRegular() {
			return candidate, nil
		}
		if statErr != nil && !errors.Is(statErr, os.ErrNotExist) {
			return "", fmt.Errorf("inspect config %q: %w", candidate, statErr)
		}

		parent := filepath.Dir(current)
		if parent == current {
			return "", fmt.Errorf("config/app.yaml not found from %q", start)
		}
		current = parent
	}
}

func validate(cfg Config) error {
	if err := validateEndpoint("business_api.http_addr", cfg.BusinessAPI.HTTPAddr); err != nil {
		return err
	}
	if err := validateEndpoint("business_api.grpc_addr", cfg.BusinessAPI.GRPCAddr); err != nil {
		return err
	}
	if cfg.BusinessAPI.HTTPAddr == cfg.BusinessAPI.GRPCAddr {
		return errors.New("business_api.http_addr and business_api.grpc_addr must differ")
	}
	if err := validateEndpoint("business_api.ai_service_grpc_url", cfg.BusinessAPI.AIServiceGRPCURL); err != nil {
		return err
	}
	if strings.TrimSpace(cfg.BusinessAPI.DatabaseDSNEnv) == "" {
		return errors.New("business_api.database_dsn_env is required")
	}
	if !envNamePattern.MatchString(cfg.BusinessAPI.DatabaseDSNEnv) {
		return fmt.Errorf("business_api.database_dsn_env %q is invalid", cfg.BusinessAPI.DatabaseDSNEnv)
	}
	if err := validateDurations(cfg.BusinessAPI.Heartbeat); err != nil {
		return err
	}
	if cfg.Shared.RequestTimeout.AsDuration() <= 0 {
		return errors.New("shared.request_timeout must be positive")
	}
	if cfg.Shared.StreamIdleTimeout.AsDuration() <= 0 {
		return errors.New("shared.stream_idle_timeout must be positive")
	}
	if cfg.Shared.RateLimitRPS <= 0 {
		return errors.New("shared.rate_limit_rps must be positive")
	}
	if cfg.Shared.Auth.AccessTokenTTL.AsDuration() <= 0 {
		return errors.New("shared.auth.access_token_ttl must be positive")
	}
	if cfg.Shared.Auth.RefreshTokenTTL.AsDuration() <= 0 {
		return errors.New("shared.auth.refresh_token_ttl must be positive")
	}
	if cfg.Shared.Auth.WebSocketTicketTTL.AsDuration() <= 0 {
		return errors.New("shared.auth.websocket_ticket_ttl must be positive")
	}
	if cfg.Shared.Auth.WebSocketTicketMaxUses != 1 {
		return errors.New("shared.auth.websocket_ticket_max_uses must be 1")
	}
	if cfg.Shared.Auth.RateLimitRPS <= 0 {
		return errors.New("shared.auth.rate_limit_rps must be positive")
	}
	if cfg.Shared.PendingActions.TTL.AsDuration() <= 0 {
		return errors.New("shared.pending_actions.ttl must be positive")
	}
	if cfg.Shared.Assistant.WaitingInputTTL.AsDuration() <= 0 {
		return errors.New("shared.assistant.waiting_input_ttl must be positive")
	}
	if cfg.Shared.Assistant.WaitingApprovalTTL.AsDuration() <= 0 {
		return errors.New("shared.assistant.waiting_approval_ttl must be positive")
	}
	if cfg.Shared.Assistant.TransitionRetention.AsDuration() <= 0 {
		return errors.New("shared.assistant.transition_retention must be positive")
	}
	if cfg.Shared.InternalAuth.RunLeaseTTL.AsDuration() <= 0 {
		return errors.New("shared.internal_auth.run_lease_ttl must be positive")
	}
	if cfg.Shared.InternalAuth.ClockSkew.AsDuration() < 0 {
		return errors.New("shared.internal_auth.clock_skew cannot be negative")
	}
	if cfg.Shared.InternalAuth.MTLSEnabled {
		for name, value := range map[string]string{
			"shared.internal_auth.cert_path":    cfg.Shared.InternalAuth.CertPathEnv,
			"shared.internal_auth.key_path":     cfg.Shared.InternalAuth.KeyPathEnv,
			"shared.internal_auth.ca_cert_path": cfg.Shared.InternalAuth.CACertPathEnv,
		} {
			if strings.TrimSpace(value) == "" {
				return fmt.Errorf("%s is required when mTLS is enabled", name)
			}
		}
		if err := validateServiceMTLSIdentity(cfg.BusinessAPI.InternalAuth); err != nil {
			return err
		}
	}
	return nil
}

func validateServiceMTLSIdentity(identity ServiceMTLSIdentityConfig) error {
	values := map[string]string{
		"business_api.internal_auth.identity":         identity.Identity,
		"business_api.internal_auth.peer_identity":    identity.PeerIdentity,
		"business_api.internal_auth.peer_server_name": identity.PeerServerName,
	}
	for name, value := range values {
		value = strings.TrimSpace(value)
		if value == "" {
			return fmt.Errorf("%s is required when mTLS is enabled", name)
		}
		if strings.ContainsAny(value, " \t\r\n/:") {
			return fmt.Errorf("%s %q must be a single identity or DNS name", name, value)
		}
	}
	if strings.EqualFold(
		strings.TrimSpace(identity.Identity),
		strings.TrimSpace(identity.PeerIdentity),
	) {
		return errors.New("business_api.internal_auth identity and peer_identity must differ")
	}
	return nil
}

// ResolveEnvironmentReference resolves a YAML ${ENV_VAR} value.
func ResolveEnvironmentReference(value string, lookupEnv func(string) (string, bool)) (string, error) {
	value = strings.TrimSpace(value)
	if !strings.HasPrefix(value, "${") || !strings.HasSuffix(value, "}") {
		return value, nil
	}
	key := strings.TrimSpace(strings.TrimSuffix(strings.TrimPrefix(value, "${"), "}"))
	if !envNamePattern.MatchString(key) {
		return "", fmt.Errorf("invalid environment reference %q", value)
	}
	resolved, ok := lookupEnv(key)
	if !ok || strings.TrimSpace(resolved) == "" {
		return "", fmt.Errorf("environment variable %s is not set", key)
	}
	return resolved, nil
}

func validateDurations(heartbeat HeartbeatConfig) error {
	values := map[string]Duration{
		"business_api.heartbeat.websocket_ping_interval": heartbeat.WebSocketPingInterval,
		"business_api.heartbeat.websocket_pong_timeout":  heartbeat.WebSocketPongTimeout,
		"business_api.heartbeat.sse_interval":            heartbeat.SSEInterval,
		"business_api.heartbeat.client_timeout":          heartbeat.ClientTimeout,
	}
	for name, value := range values {
		if value.AsDuration() <= 0 {
			return fmt.Errorf("%s must be positive", name)
		}
	}
	return nil
}

func validateEndpoint(name, value string) error {
	value = strings.TrimSpace(value)
	if value == "" {
		return fmt.Errorf("%s is required", name)
	}
	if strings.Contains(value, "://") {
		return fmt.Errorf("%s must be host:port without a URL scheme", name)
	}

	host, portText, err := net.SplitHostPort(value)
	if err != nil {
		return fmt.Errorf("%s %q is invalid: %w", name, value, err)
	}
	if strings.TrimSpace(host) == "" {
		return fmt.Errorf("%s %q must include a host", name, value)
	}
	port, err := strconv.Atoi(portText)
	if err != nil || port < 1 || port > 65535 {
		return fmt.Errorf("%s %q has an invalid port", name, value)
	}
	return nil
}

func envValue(lookupEnv func(string) (string, bool), key string) string {
	value, _ := lookupEnv(key)
	return value
}
