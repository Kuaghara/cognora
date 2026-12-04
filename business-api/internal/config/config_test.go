package config

import (
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func baseEnv() map[string]string {
	return map[string]string{
		"BUSINESS_DB_DSN":           "cognora:pass@tcp(127.0.0.1:3306)/cognora?parseTime=true&charset=utf8mb4&loc=UTC",
		"JWT_SIGNING_KEY":           "0123456789abcdef0123456789abcdef",
		"INTERNAL_AUTH_SIGNING_KEY": "fedcba9876543210fedcba9876543210",
		"MTLS_CERT_PATH":            "/certs/business-api.crt",
		"MTLS_KEY_PATH":             "/certs/business-api.key",
		"MTLS_CA_CERT_PATH":         "/certs/dev-ca.crt",
	}
}

func mapLookup(env map[string]string) func(string) (string, bool) {
	return func(key string) (string, bool) {
		val, ok := env[key]
		return val, ok
	}
}

func TestLoadAppYAMLProfiles(t *testing.T) {
	yamlPath := filepath.Join("..", "..", "..", "config", "app.yaml")

	tests := []struct {
		name         string
		profile      string
		wantHTTPAddr string
		wantRedisURL string
	}{
		{
			name:         "local profile",
			profile:      "local",
			wantHTTPAddr: "127.0.0.1:8080",
			wantRedisURL: "redis://127.0.0.1:6379/0",
		},
		{
			name:         "docker profile",
			profile:      "docker",
			wantHTTPAddr: "0.0.0.0:8080",
			wantRedisURL: "redis://redis:6379/0",
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			env := baseEnv()
			env["APP_PROFILE"] = tc.profile
			cfg, err := LoadWithEnv(yamlPath, mapLookup(env))
			if err != nil {
				t.Fatalf("LoadWithEnv() error = %v", err)
			}
			if cfg.BusinessAPI.HTTPAddr != tc.wantHTTPAddr {
				t.Fatalf("HTTPAddr = %q, want %q", cfg.BusinessAPI.HTTPAddr, tc.wantHTTPAddr)
			}
			if cfg.BusinessAPI.RedisURL != tc.wantRedisURL {
				t.Fatalf("RedisURL = %q, want %q", cfg.BusinessAPI.RedisURL, tc.wantRedisURL)
			}
			if cfg.BusinessAPI.Redis.KeyPrefix != "cognora:" {
				t.Fatalf("KeyPrefix = %q, want cognora:", cfg.BusinessAPI.Redis.KeyPrefix)
			}
			if cfg.BusinessAPI.Redis.PhotoReferenceTTL.Std() != 30*time.Minute {
				t.Fatalf("PhotoReferenceTTL = %v, want 30m", cfg.BusinessAPI.Redis.PhotoReferenceTTL.Std())
			}
			if cfg.Shared.GRPC.MaxRecvMsgBytes != 12<<20 || cfg.Shared.GRPC.MaxSendMsgBytes != 12<<20 {
				t.Fatalf("unexpected gRPC caps: %+v", cfg.Shared.GRPC)
			}
			if cfg.Shared.Auth.RefreshTokenTTL.Std() != 30*24*time.Hour {
				t.Fatalf("RefreshTokenTTL = %v, want 30d", cfg.Shared.Auth.RefreshTokenTTL.Std())
			}
			if cfg.Shared.Assistant.TransitionRetention.Std() != 90*24*time.Hour {
				t.Fatalf("TransitionRetention = %v, want 90d", cfg.Shared.Assistant.TransitionRetention.Std())
			}
			if cfg.Shared.InternalAuth.CertPath != "/certs/business-api.crt" {
				t.Fatalf("CertPath = %q", cfg.Shared.InternalAuth.CertPath)
			}
		})
	}
}

func TestLoadValidationFailures(t *testing.T) {
	yamlPath := filepath.Join("..", "..", "..", "config", "app.yaml")

	tests := []struct {
		name    string
		mutate  func(map[string]string)
		wantErr string
	}{
		{
			name:    "unknown profile",
			mutate:  func(e map[string]string) { e["APP_PROFILE"] = "staging" },
			wantErr: "unknown app profile",
		},
		{
			name:    "missing dsn",
			mutate:  func(e map[string]string) { delete(e, "BUSINESS_DB_DSN") },
			wantErr: "BUSINESS_DB_DSN",
		},
		{
			name:    "short jwt key",
			mutate:  func(e map[string]string) { e["JWT_SIGNING_KEY"] = "too-short" },
			wantErr: "JWT_SIGNING_KEY",
		},
		{
			name:    "short internal key",
			mutate:  func(e map[string]string) { e["INTERNAL_AUTH_SIGNING_KEY"] = "short" },
			wantErr: "INTERNAL_AUTH_SIGNING_KEY",
		},
		{
			name:    "missing mtls cert",
			mutate:  func(e map[string]string) { delete(e, "MTLS_CERT_PATH") },
			wantErr: "MTLS_CERT_PATH",
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			env := baseEnv()
			tc.mutate(env)
			_, err := LoadWithEnv(yamlPath, mapLookup(env))
			if err == nil || !strings.Contains(err.Error(), tc.wantErr) {
				t.Fatalf("LoadWithEnv() error = %v, want containing %q", err, tc.wantErr)
			}
		})
	}
}
