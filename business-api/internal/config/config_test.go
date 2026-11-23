package config

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const validConfig = `app_profile: local
profiles:
  local:
    business_api:
      http_addr: "127.0.0.1:8080"
      grpc_addr: "127.0.0.1:9092"
      ai_service_grpc_url: "127.0.0.1:9090"
      database_dsn_env: "BUSINESS_DB_DSN"
      heartbeat:
        websocket_ping_interval: "25s"
        websocket_pong_timeout: "45s"
        sse_interval: "15s"
        client_timeout: "45s"
  docker:
    business_api:
      http_addr: "0.0.0.0:8080"
      grpc_addr: "0.0.0.0:9092"
      ai_service_grpc_url: "ai-service:9090"
      database_dsn_env: "BUSINESS_DB_DSN"
      heartbeat:
        websocket_ping_interval: "25s"
        websocket_pong_timeout: "45s"
        sse_interval: "15s"
        client_timeout: "45s"
shared:
  request_timeout: "30s"
  stream_idle_timeout: "45s"
  rate_limit_rps: 20
  auth:
    access_token_ttl: "15m"
    refresh_token_ttl: "30d"
    websocket_ticket_ttl: "60s"
    websocket_ticket_max_uses: 1
    rate_limit_rps: 5
  internal_auth:
    run_lease_ttl: "10m"
    clock_skew: "30s"
  pending_actions:
    ttl: "15m"
  assistant:
    waiting_input_ttl: "30m"
    waiting_approval_ttl: "15m"
    transition_retention: "90d"
`

func TestLoadUsesConfigDefaultProfile(t *testing.T) {
	path := writeConfig(t, validConfig)
	cfg, err := Load(Options{
		Path:      path,
		LookupEnv: func(string) (string, bool) { return "", false },
	})
	if err != nil {
		t.Fatalf("Load returned error: %v", err)
	}

	if cfg.Profile != "local" {
		t.Fatalf("profile = %q, want local", cfg.Profile)
	}
	if cfg.BusinessAPI.HTTPAddr != "127.0.0.1:8080" {
		t.Fatalf("HTTP address = %q", cfg.BusinessAPI.HTTPAddr)
	}
	if cfg.Shared.RequestTimeout.AsDuration().Seconds() != 30 {
		t.Fatalf("request timeout = %s, want 30s", cfg.Shared.RequestTimeout)
	}
	if cfg.BusinessAPI.Heartbeat.WebSocketPingInterval.AsDuration() != 25*time.Second {
		t.Fatalf("websocket ping interval = %s, want 25s", cfg.BusinessAPI.Heartbeat.WebSocketPingInterval)
	}
	if cfg.BusinessAPI.Heartbeat.WebSocketPongTimeout.AsDuration() != 45*time.Second {
		t.Fatalf("websocket pong timeout = %s, want 45s", cfg.BusinessAPI.Heartbeat.WebSocketPongTimeout)
	}
	if cfg.Shared.Auth.AccessTokenTTL.AsDuration().Minutes() != 15 {
		t.Fatalf("access token TTL = %s, want 15m", cfg.Shared.Auth.AccessTokenTTL)
	}
	if cfg.Shared.Auth.RateLimitRPS != 5 {
		t.Fatalf("auth rate limit = %d, want 5", cfg.Shared.Auth.RateLimitRPS)
	}
	if cfg.Shared.InternalAuth.ClockSkew.AsDuration() != 30*time.Second {
		t.Fatalf("clock skew = %s, want 30s", cfg.Shared.InternalAuth.ClockSkew)
	}
	if cfg.Shared.PendingActions.TTL.AsDuration() != 15*time.Minute {
		t.Fatalf("pending action TTL = %s, want 15m", cfg.Shared.PendingActions.TTL)
	}
	if cfg.Shared.Assistant.WaitingInputTTL.AsDuration() != 30*time.Minute {
		t.Fatalf("waiting input TTL = %s, want 30m", cfg.Shared.Assistant.WaitingInputTTL)
	}
	if cfg.Shared.Assistant.WaitingApprovalTTL.AsDuration() != 15*time.Minute {
		t.Fatalf("waiting approval TTL = %s, want 15m", cfg.Shared.Assistant.WaitingApprovalTTL)
	}
}

func TestLoadEnvironmentProfileOverridesFile(t *testing.T) {
	path := writeConfig(t, validConfig)
	cfg, err := Load(Options{
		Path: path,
		LookupEnv: func(key string) (string, bool) {
			if key == envProfile {
				return "docker", true
			}
			return "", false
		},
	})
	if err != nil {
		t.Fatalf("Load returned error: %v", err)
	}

	if cfg.Profile != "docker" {
		t.Fatalf("profile = %q, want docker", cfg.Profile)
	}
	if cfg.BusinessAPI.AIServiceGRPCURL != "ai-service:9090" {
		t.Fatalf("AI service address = %q", cfg.BusinessAPI.AIServiceGRPCURL)
	}
}

func TestLoadUsesEnvironmentConfigPath(t *testing.T) {
	path := writeConfig(t, validConfig)
	cfg, err := Load(Options{
		LookupEnv: func(key string) (string, bool) {
			if key == envConfigFile {
				return path, true
			}
			return "", false
		},
	})
	if err != nil {
		t.Fatalf("Load returned error: %v", err)
	}
	if cfg.SourcePath != path {
		t.Fatalf("source path = %q, want %q", cfg.SourcePath, path)
	}
}

func TestLoadRejectsUnknownProfile(t *testing.T) {
	path := writeConfig(t, validConfig)
	_, err := Load(Options{
		Path:      path,
		Profile:   "missing",
		LookupEnv: func(string) (string, bool) { return "", false },
	})
	if err == nil || !strings.Contains(err.Error(), "does not exist") {
		t.Fatalf("error = %v, want missing profile error", err)
	}
}

func TestLoadRejectsInvalidAddress(t *testing.T) {
	invalid := strings.Replace(validConfig, `http_addr: "127.0.0.1:8080"`, `http_addr: "http://127.0.0.1:8080"`, 1)
	path := writeConfig(t, invalid)
	_, err := Load(Options{
		Path:      path,
		LookupEnv: func(string) (string, bool) { return "", false },
	})
	if err == nil || !strings.Contains(err.Error(), "URL scheme") {
		t.Fatalf("error = %v, want invalid address error", err)
	}
}

func TestLoadRejectsInvalidDuration(t *testing.T) {
	invalid := strings.Replace(validConfig, `request_timeout: "30s"`, `request_timeout: "later"`, 1)
	path := writeConfig(t, invalid)
	_, err := Load(Options{
		Path:      path,
		LookupEnv: func(string) (string, bool) { return "", false },
	})
	if err == nil || !strings.Contains(err.Error(), "parse duration") {
		t.Fatalf("error = %v, want duration parse error", err)
	}
}

func TestLoadRejectsMissingFile(t *testing.T) {
	missing := filepath.Join(t.TempDir(), "missing.yaml")
	_, err := Load(Options{
		Path:      missing,
		LookupEnv: func(string) (string, bool) { return "", false },
	})
	if err == nil || !strings.Contains(err.Error(), "read config") {
		t.Fatalf("error = %v, want read error", err)
	}
}

func TestLoadReadsRepositoryConfiguration(t *testing.T) {
	cfg, err := Load(Options{
		LookupEnv: func(string) (string, bool) { return "", false },
	})
	if err != nil {
		t.Fatalf("Load repository config: %v", err)
	}
	if cfg.Profile != "docker" {
		t.Fatalf("repository profile = %q, want docker", cfg.Profile)
	}
}

func TestLoadRequiresServiceMTLSIdentity(t *testing.T) {
	mtlsConfig := strings.Replace(validConfig, `database_dsn_env: "BUSINESS_DB_DSN"`, `database_dsn_env: "BUSINESS_DB_DSN"
      internal_auth:
        identity: "business-api"
        peer_identity: "ai-service"
        peer_server_name: "ai-service"`, 1)
	mtlsConfig = strings.Replace(mtlsConfig, `internal_auth:
    run_lease_ttl: "10m"`, `internal_auth:
    mtls_enabled: true
    cert_path: "${MTLS_CERT_PATH}"
    key_path: "${MTLS_KEY_PATH}"
    ca_cert_path: "${MTLS_CA_CERT_PATH}"
    run_lease_ttl: "10m"`, 1)
	path := writeConfig(t, mtlsConfig)
	if _, err := Load(Options{
		Path:      path,
		LookupEnv: func(string) (string, bool) { return "", false },
	}); err != nil {
		t.Fatalf("Load valid mTLS config: %v", err)
	}

	invalid := strings.Replace(mtlsConfig, `peer_server_name: "ai-service"`, `peer_server_name: "ai-service:9090"`, 1)
	path = writeConfig(t, invalid)
	_, err := Load(Options{
		Path:      path,
		LookupEnv: func(string) (string, bool) { return "", false },
	})
	if err == nil || !strings.Contains(err.Error(), "peer_server_name") {
		t.Fatalf("error = %v, want invalid peer server name", err)
	}
}
func writeConfig(t *testing.T, content string) string {
	t.Helper()
	path := filepath.Join(t.TempDir(), "app.yaml")
	if err := os.WriteFile(path, []byte(content), 0o600); err != nil {
		t.Fatalf("write config: %v", err)
	}
	return path
}
